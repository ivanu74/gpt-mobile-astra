package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream

// Count actual reads, including bytes from files that subsequently fail validation.
internal class ShareBudget(private var remaining: Long = AstraDocuments.MAX_BYTES) {
    fun limit(input: InputStream, checkActive: () -> Unit): InputStream = object : FilterInputStream(input) {
        override fun read(): Int {
            checkActive()
            val byte = super.read()
            if (byte >= 0) spend(1)
            return byte
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            checkActive()
            val count = super.read(bytes, offset, minOf(length.toLong(), remaining + 1).toInt())
            if (count > 0) spend(count)
            return count
        }
    }

    private fun spend(count: Int) {
        require(count <= remaining)
        remaining -= count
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
