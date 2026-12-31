package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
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
import androidx.compose.material.icons.outlined.AudioFile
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.model.AstraAudio
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalAudioSupported = compositionLocalOf { false }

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
    val supported = rememberUpdatedState(LocalAudioSupported.current)
    val currentDrafts = rememberUpdatedState(drafts)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && enabled && !importing.value) {
            importing.value = true
            scope.launch {
                var pending: ChatAttachment? = null
                var error = R.string.astra_document_error
                try {
                    val name = withContext(Dispatchers.IO) { documentName(context, uri) }
                    val audio = name.endsWith(".mp3", ignoreCase = true)
                    if (audio) {
                        error = R.string.astra_audio_invalid
                        if (!supported.value) {
                            Toast.makeText(context, R.string.astra_audio_profile, Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        if (currentDrafts.value.any { it.attachment?.isAudio == true }) {
                            Toast.makeText(context, R.string.astra_audio_count, Toast.LENGTH_LONG).show()
                            return@launch
                        }
                    }
                    val budget = documentBudget(currentDrafts.value)
                    withContext(Dispatchers.IO) {
                        val directory = File(context.filesDir, "attachments")
                        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
                        val resolver = context.contentResolver
                        val type = resolver.getType(uri)
                        if (!audio) require(type?.startsWith("audio/", ignoreCase = true) != true)
                        checkNotNull(resolver.openInputStream(uri)).use { stream ->
                            if (audio) {
                                val recording = AstraAudio.importFile(directory, name, type, stream, budget)
                                pending = recording
                                checkAudioTrack(recording.localFilePath)
                            } else {
                                pending = AstraDocuments.importFile(directory, name, stream, budget)
                            }
                        }
                    }
                    if (audio && !supported.value) {
                        Toast.makeText(context, R.string.astra_audio_profile, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    check(accept(checkNotNull(pending)))
                    pending = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    val reason = when (failure) {
                        is AstraAudio.TooLong -> R.string.astra_audio_duration
                        is AstraAudio.TooLarge -> R.string.astra_audio_size
                        else -> error
                    }
                    Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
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
            Icon(Icons.Outlined.Description, stringResource(if (supported.value) R.string.astra_attach_audio_document else R.string.astra_attach_document))
        }
    }
}

private fun checkAudioTrack(path: String) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(path)
        require(extractor.trackCount == 1)
        val track = extractor.getTrackFormat(0)
        require(track.getString(MediaFormat.KEY_MIME) == AstraAudio.MIME)
        require(track.getInteger(MediaFormat.KEY_SAMPLE_RATE) in 8000..48000)
        require(track.getInteger(MediaFormat.KEY_CHANNEL_COUNT) in 1..2)
        extractor.selectTrack(0)
        require(extractor.sampleSize > 0)
    } finally {
        extractor.release()
    }
}

private fun documentName(context: Context, uri: Uri): String {
    require(uri.scheme == "content")
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
    val name = context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
    return requireNotNull(name).substringAfterLast('/').substringAfterLast('\\').trim().also {
        require(it.length <= 255 && it.none(Char::isISOControl))
        require(it.endsWith(".mp3", true) || AstraDocuments.mimeType(it) != null)
    }
}

@Composable
internal fun DocumentCard(document: ChatAttachment, onRemove: (() -> Unit)? = null) {
    val name = document.resolvedDisplayName
    val size = Formatter.formatShortFileSize(LocalContext.current, document.sizeBytes)
    val description = if (document.isAudio) {
        val seconds = ((document.durationMs ?: 0) + 500) / 1000
        String.format(Locale.ROOT, "MP3 · %02d:%02d", seconds / 60, seconds % 60)
    } else {
        name.substringAfterLast('.').uppercase()
    }
    Card(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (document.isAudio) Icon(Icons.Outlined.AudioFile, null, Modifier.padding(start = 12.dp))
            Column(Modifier.width(176.dp).padding(12.dp)) {
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                Text("$description · $size", style = MaterialTheme.typography.bodySmall)
                if (document.isAudio && onRemove != null) {
                    Text(stringResource(R.string.astra_audio_this_turn), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove) {
                    val label = if (document.isAudio) R.string.astra_remove_audio else R.string.astra_remove_document
                    Icon(Icons.Outlined.Close, stringResource(label, name))
                }
            }
        }
    }
}
