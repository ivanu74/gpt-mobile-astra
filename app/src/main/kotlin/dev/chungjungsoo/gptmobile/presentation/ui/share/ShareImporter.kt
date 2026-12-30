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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class ShareDraft(val text: String, val file: ChatAttachment? = null) {
    val document = file?.let(AstraDocuments::isDocument) == true
}

@Singleton
internal class ShareImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val database: ChatDatabaseV2
) {
    private val staging get() = File(context.noBackupFilesDir, "share_inbox")
    private val attachments get() = File(context.filesDir, "attachments/shared")
    private var swept = false

    // IO only. Before allocating the first draft, collect references in one pass.
    // A saved or duplicated message owns its file, even if the original chat is gone.
    @Synchronized
    fun sweepPreviousProcess() {
        if (swept) return
        swept = true
        sweepShares(staging, emptySet())
        if (attachments.listFiles().isNullOrEmpty()) return
        val retained = mutableSetOf<String>()
        val query = "SELECT attachments FROM messages_v2 WHERE instr(attachments, '/attachments/shared/') > 0"
        database.openHelper.readableDatabase.query(query).use { rows ->
            while (rows.moveToNext()) {
                val json = rows.getString(0)
                shareDirectoryId.findAll(json).forEach { retained.add(it.value) }
            }
        }
        sweepShares(attachments, retained)
    }

    suspend fun stage(payload: SharePayload<Uri>): ShareDraft {
        val uri = payload.stream ?: return ShareDraft(payload.text)
        val directory = File(staging, UUID.randomUUID().toString())
        check(directory.mkdirs())
        try {
            return ShareDraft(payload.text, readOne(uri, directory))
        } catch (failure: Throwable) {
            directory.deleteRecursively()
            throw failure
        }
    }

    // Transfer only an app-created directory. No fallback to a partial cross-volume copy.
    fun promote(draft: ShareDraft): ShareDraft {
        val source = draft.file ?: return draft
        val file = File(source.localFilePath)
        val directory = checkNotNull(file.parentFile)
        check(directory.parentFile == staging && shareDirectoryId.matches(directory.name))
        check(file.length() == source.sizeBytes)
        check(attachments.isDirectory || attachments.mkdirs() || attachments.isDirectory)
        val destination = File(attachments, directory.name)
        val path = File(destination, file.name).path
        val result = ShareDraft(draft.text, source.copy(localFilePath = path, preparedFilePath = path))
        check(!destination.exists() && directory.renameTo(destination))
        return result
    }

    fun discard(draft: ShareDraft) {
        val directory = draft.file?.let { File(it.localFilePath).parentFile } ?: return
        if (directory.parentFile in listOf(staging, attachments) && shareDirectoryId.matches(directory.name)) {
            directory.deleteRecursively()
        }
    }

    private suspend fun readOne(uri: Uri, directory: File): ChatAttachment {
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
        coroutine.ensureActive()
        return requireNotNull(resolver.openInputStream(uri)).use { stream ->
            val input = ShareBudget().limit(stream) { coroutine.ensureActive() }
            if (format.isImage) {
                val image = copySharedImage(directory, format.extension, input)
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
                verifyDocument(File(document.localFilePath), format.extension)
                document
            }
        }
    }
}
