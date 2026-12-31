package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import java.io.File
import java.io.InputStream

internal object AstraAudio {
    const val MIME = "audio/mpeg"
    const val MAX_BYTES = 15L * 1024 * 1024

    // Include the encoder delay, padding and optional seek frame of a five-minute recording.
    const val MAX_DURATION_MS = 300_250L
    private val pickerTypes = setOf(null, "", MIME, "audio/mp3", "audio/x-mp3", "audio/x-mpeg", "application/octet-stream")

    fun supports(platform: PlatformV2) = AstraDocuments.supports(platform) && platform.model == "gpt-6.3-astra"

    fun valid(file: ChatAttachment): Boolean = file.mimeType == MIME &&
        file.resolvedDisplayName.endsWith(".mp3", true) &&
        file.sizeBytes in 1..MAX_BYTES &&
        (file.durationMs ?: 0L) in 1..MAX_DURATION_MS

    class TooLarge : IllegalArgumentException()
    class TooLong : IllegalArgumentException()

    fun importFile(directory: File, name: String, mime: String?, input: InputStream, remainingBytes: Long): ChatAttachment {
        require(name.endsWith(".mp3", true) && mime?.substringBefore(';')?.trim()?.lowercase() in pickerTypes)
        val limit = minOf(MAX_BYTES, remainingBytes)
        val file = File.createTempFile("audio-", ".mp3", directory)
        try {
            var size = 0L
            file.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    require(count > 0)
                    size += count
                    if (size > limit) throw TooLarge()
                    output.write(buffer, 0, count)
                }
            }
            val duration = mp3Duration(file)
            return ChatAttachment(file.absolutePath, file.absolutePath, name, MIME, size, durationMs = duration)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }
}
