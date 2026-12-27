package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun documentBudget(drafts: List<ChatAttachmentDraft>): Long {
    var remaining = AstraDocuments.MAX_BYTES
    for (draft in drafts) {
        val bytes = draft.attachment?.sizeBytes ?: return 0L
        if (bytes !in 1L..remaining) return 0L
        remaining -= bytes
    }
    return remaining
}

internal fun importedDraft(document: ChatAttachment): ChatAttachmentDraft =
    ChatAttachmentDraft.fromAttachment(document).copy(cleanupOnDiscard = true)

@Composable
internal fun DocumentPicker(
    enabled: Boolean,
    importing: MutableState<Boolean>,
    drafts: List<ChatAttachmentDraft>,
    accept: (ChatAttachment) -> Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && enabled && !importing.value) {
            importing.value = true
            scope.launch {
                var pending: ChatAttachment? = null
                try {
                    withContext(Dispatchers.IO) {
                        val name = documentName(context, uri)
                        val directory = File(context.filesDir, "attachments")
                        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
                        checkNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                            pending = AstraDocuments.importFile(directory, name, stream, documentBudget(drafts))
                        }
                    }
                    check(accept(checkNotNull(pending)))
                    pending = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.astra_document_error, Toast.LENGTH_LONG).show()
                } finally {
                    importing.value = false
                    pending?.let { unused ->
                        withContext(NonCancellable + Dispatchers.IO) { File(unused.localFilePath).delete() }
                    }
                }
            }
        }
    }
    IconButton(
        enabled = enabled && !importing.value && documentBudget(drafts) > 0,
        onClick = { picker.launch(arrayOf("*/*")) }
    ) {
        if (importing.value) {
            CircularProgressIndicator()
        } else {
            Icon(Icons.Outlined.Description, stringResource(R.string.astra_attach_document))
        }
    }
}

private fun documentName(context: Context, uri: Uri): String {
    require(uri.scheme == "content")
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
    val name = context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
    return requireNotNull(name).substringAfterLast('/').substringAfterLast('\\').trim().also {
        require(it.length <= 255 && it.none(Char::isISOControl) && AstraDocuments.mimeType(it) != null)
    }
}

@Composable
internal fun DocumentCard(document: ChatAttachment, onRemove: (() -> Unit)? = null) {
    val name = document.resolvedDisplayName
    val size = Formatter.formatShortFileSize(LocalContext.current, document.sizeBytes)
    Card(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(176.dp).padding(12.dp)) {
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                Text("${name.substringAfterLast('.').uppercase()} · $size", style = MaterialTheme.typography.bodySmall)
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.astra_remove_document, name))
                }
            }
        }
    }
}
