package dev.chungjungsoo.gptmobile.presentation.ui.share

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.chungjungsoo.gptmobile.data.database.ChatDatabaseV2
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.util.FileUtils
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class ShareDraft(
    val text: String,
    val files: List<ChatAttachment>,
    val rejected: Int,
    val directory: File
)

@Singleton
internal class ShareImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val database: ChatDatabaseV2
) {
    private val root get() = File(context.noBackupFilesDir, "shared_attachments")
    private var swept = false

    // Run once per process, before allocating any new drafts. A handed-off copy can
    // already belong to a saved message (including a duplicate in another chat).
    @Synchronized
    fun sweepPreviousProcess() {
        if (swept) return
        swept = true
        val directories = root.listFiles() ?: return
        for (directory in directories) {
            if (!directory.isDirectory || !directory.name.matches(Regex("[a-f0-9-]{36}"))) continue
            val referenced = database.openHelper.readableDatabase.query(
                "SELECT 1 FROM messages_v2 WHERE instr(attachments, ?) > 0 LIMIT 1",
                arrayOf(directory.name)
            ).use { it.moveToFirst() }
            if (!referenced) directory.deleteRecursively()
        }
    }

    // IO dispatcher only. Do not retain grants, resolve paths or call a provider API.
    suspend fun import(payload: SharePayload<Uri>): ShareDraft {
        val directory = File(root, UUID.randomUUID().toString())
        val files = mutableListOf<ChatAttachment>()
        val budget = ShareBudget()
        try {
            if (payload.streams.isNotEmpty()) check(directory.mkdirs())
            for (uri in payload.streams) {
                currentCoroutineContext().ensureActive()
                try {
                    files.add(readOne(uri, directory, budget))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The sender controls exception messages. Show a count, never raw details.
                }
            }
            require(files.isNotEmpty() || payload.text.isNotBlank())
            return ShareDraft(payload.text, files, payload.streams.size - files.size, directory)
        } catch (failure: Throwable) {
            directory.deleteRecursively()
            throw failure
        }
    }

    private suspend fun readOne(uri: Uri, directory: File, budget: ShareBudget): ChatAttachment {
        require(uri.scheme == "content" && uri.isHierarchical && externalAuthority(uri.encodedAuthority, context.packageName))
        val grant = context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        require(grant == PackageManager.PERMISSION_GRANTED)
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
        val format = shareFormat(name, resolver.getType(uri))
        val coroutine = currentCoroutineContext()
        var pending: File? = null
        try {
            val attachment = requireNotNull(resolver.openInputStream(uri)).use { stream ->
                val input = budget.limit(stream) { coroutine.ensureActive() }
                if (format.isImage) {
                    val image = copySharedImage(directory, format.extension, input)
                    pending = image
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(image.path, options)
                    require(options.outMimeType == format.mime && options.outWidth > 0 && options.outHeight > 0)
                    require(options.outWidth.toLong() * options.outHeight <= 100_000_000L)
                    val sample = BitmapFactory.Options().apply {
                        inSampleSize = FileUtils.calculateImageInSampleSize(options.outWidth, options.outHeight, 256)
                    }
                    requireNotNull(BitmapFactory.decodeFile(image.path, sample)).recycle()
                    ChatAttachment(image.path, image.path, format.name, format.mime, image.length(), options.outWidth, options.outHeight)
                } else {
                    val document = AstraDocuments.importFile(directory, format.name, input, AstraDocuments.MAX_BYTES)
                    val file = File(document.localFilePath)
                    pending = file
                    verifyDocument(file, format.extension)
                    document
                }
            }
            pending = null
            return attachment
        } finally {
            pending?.delete()
        }
    }
}
