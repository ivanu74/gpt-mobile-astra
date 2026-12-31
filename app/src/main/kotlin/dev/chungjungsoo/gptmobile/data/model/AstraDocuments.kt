package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import java.io.File
import java.io.InputStream

internal object AstraDocuments {
    const val MAX_BYTES = 49_999_999L
    private val types = mapOf(
        "pdf" to "application/pdf",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "csv" to "text/csv",
        "tsv" to "text/tab-separated-values",
        "md" to "text/markdown",
        "json" to "application/json"
    )
    private val plainText = setOf(
        "txt", "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "go", "rs", "swift", "c", "cpp", "h", "hpp",
        "cs", "rb", "php", "sql", "sh", "xml", "html", "css", "yaml", "yml", "toml", "gradle", "log"
    )

    fun supports(platform: PlatformV2): Boolean = platform.compatibleType == ClientType.OPENAI &&
        ModelConstants.isOfficialOpenAiApiUrl(platform.apiUrl)

    // Audio shares the document picker, card and Files API, but not the document import allowlist (Android Share).
    fun isDocument(attachment: ChatAttachment): Boolean = AstraAudio.valid(attachment) ||
        (!attachment.mimeType.startsWith("image/", ignoreCase = true) && mimeType(attachment.resolvedDisplayName) != null)

    fun validateRequest(attachments: List<ChatAttachment>, platform: PlatformV2) {
        val audio = attachments.filter { it.isAudio }
        if (audio.isNotEmpty()) {
            check(audio.size == 1 && AstraAudio.valid(audio.single())) { "Attach one valid MP3 of up to five minutes and 15 MiB." }
            check(AstraAudio.supports(platform)) { "Audio requires GPT-6.3 Astra on the official OpenAI API." }
        }
        if (attachments.none(::isDocument)) return
        check(supports(platform)) { "Documents require the official OpenAI endpoint." }
        var remaining = MAX_BYTES
        for (attachment in attachments) {
            check(attachment.sizeBytes in 1L..remaining) { "Attachments must be nonempty and total less than 50 MB." }
            remaining -= attachment.sizeBytes
        }
    }

    fun mimeType(name: String): String? {
        val extension = name.substringAfterLast('.', "").lowercase()
        return if (extension in plainText) "text/plain" else types[extension]
    }

    // Keep the source name for display, but use a text extension for source code on the wire.
    fun uploadName(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        val safeName = name.take(120).replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (extension in plainText && extension != "txt") "$safeName.txt" else "${safeName.substringBeforeLast('.')}.$extension"
    }

    // The caller owns the stream. Never trust the picker-reported size or use its name as a path.
    fun importFile(directory: File, name: String, input: InputStream, remainingBytes: Long): ChatAttachment {
        val mime = requireNotNull(mimeType(name)) { "Unsupported document format" }
        val limit = remainingBytes.coerceAtMost(MAX_BYTES)
        require(limit > 0) { "Document size limit exceeded" }
        val file = File.createTempFile("document-", ".${name.substringAfterLast('.').lowercase()}", directory)
        try {
            var total = 0L
            file.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= limit) { "Document size limit exceeded" }
                    output.write(buffer, 0, count)
                }
            }
            require(total > 0) { "Empty document" }
            return ChatAttachment(file.absolutePath, file.absolutePath, name, mime, total)
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }
}
