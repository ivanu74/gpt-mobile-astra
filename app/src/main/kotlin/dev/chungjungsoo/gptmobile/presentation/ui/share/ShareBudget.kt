package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream

internal class ShareTooLarge : IllegalArgumentException()

// Permit a one-byte EOF probe at the limit. After overflow never touch the stream again.
internal class ShareBudget(private var remaining: Long = AstraDocuments.MAX_BYTES) {
    fun limit(input: InputStream, checkActive: () -> Unit): InputStream = object : FilterInputStream(input) {
        override fun read(): Int {
            checkActive()
            if (remaining < 0) throw ShareTooLarge()
            val byte = super.read()
            if (byte >= 0) spend(1)
            return byte
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            checkActive()
            if (remaining < 0) throw ShareTooLarge()
            val count = super.read(bytes, offset, minOf(length.toLong(), remaining + 1).toInt())
            require(count != 0 || length == 0)
            if (count > 0) spend(count)
            return count
        }

        override fun skip(count: Long): Long = 0L
    }

    private fun spend(count: Int) {
        remaining -= count
        if (remaining < 0) throw ShareTooLarge()
    }
}

internal fun copySharedImage(directory: File, extension: String, input: InputStream): File {
    val file = File.createTempFile("image-", ".$extension", directory)
    try {
        file.outputStream().use { require(input.copyTo(it) > 0) }
        return file
    } catch (failure: Throwable) {
        file.delete()
        throw failure
    }
}
