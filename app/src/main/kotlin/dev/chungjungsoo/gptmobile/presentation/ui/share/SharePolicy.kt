package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import java.io.File
import java.util.zip.ZipFile

internal const val SHARE_ITEM_LIMIT = 16
internal const val SHARE_TEXT_LIMIT = 200_000

internal class MultipleSharedFiles : IllegalArgumentException()
internal class SharePayload<T>(val text: String, val stream: T?)

// Android can mirror EXTRA_STREAM and EXTRA_TEXT into ClipData. Reject the whole
// operation, including its caption, if there is more than one distinct file.
internal fun <T> sharePayload(text: List<String>, streams: List<T>): SharePayload<T> {
    val unique = streams.distinct()
    if (unique.size > 1) throw MultipleSharedFiles()
    val lines = text.filter { it.isNotBlank() }.distinct()
    require(lines.sumOf { it.length.toLong() } + (lines.size - 1).coerceAtLeast(0) <= SHARE_TEXT_LIMIT)
    require(lines.isNotEmpty() || unique.isNotEmpty())
    return SharePayload(lines.joinToString("\n"), unique.singleOrNull())
}

internal fun externalAuthority(authority: String?, ownPackage: String): Boolean =
    !authority.isNullOrBlank() &&
        authority.all { it.isLetterOrDigit() || it in "._-" } &&
        !authority.equals(ownPackage, ignoreCase = true) &&
        !authority.startsWith("$ownPackage.", ignoreCase = true)

private val imageTypes = mapOf(
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "png" to "image/png",
    "gif" to "image/gif",
    "webp" to "image/webp",
    "bmp" to "image/bmp"
)

internal class ShareFormat(val name: String, val mime: String) {
    val isImage = mime.startsWith("image/")
    val extension = name.substringAfterLast('.').lowercase()
}

internal fun shareFormat(displayName: String?, reportedType: String?): ShareFormat {
    val reported = reportedType?.substringBefore(';')?.trim()?.lowercase()
    val fallback = imageTypes.entries.firstOrNull { it.value == reported }?.key
    val name = displayName?.takeIf { it.isNotBlank() } ?: "image.${requireNotNull(fallback)}"
    require(name.length <= 255 && name.none { it == '/' || it == '\\' || it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
    val ext = name.substringAfterLast('.', "").lowercase()
    val mime = imageTypes[ext] ?: requireNotNull(AstraDocuments.mimeType(name))
    val generic = reported.isNullOrEmpty() || reported == "*/*" || reported == "application/octet-stream"
    val compatible = when {
        mime.startsWith("image/") -> reported == "image/*" || (mime == "image/jpeg" && reported == "image/jpg")
        mime.startsWith("text/") || ext == "json" -> reported?.startsWith("text/") == true ||
            reported in setOf("application/json", "application/xml", "application/javascript", "application/yaml", "application/x-yaml", "application/x-sh", "application/x-python", "application/x-kotlin", "application/sql")
        ext in setOf("docx", "xlsx", "pptx") -> reported == "application/zip"
        else -> false
    }
    require(generic || reported == mime || compatible)
    return ShareFormat(name, mime)
}

// Lightweight format checks only. Never extract, execute or render a shared document.
internal fun verifyDocument(file: File, extension: String) {
    val prefix = ByteArray(4096)
    val count = file.inputStream().use { it.read(prefix) }
    require(count > 0)
    when (extension) {
        "pdf" -> require(String(prefix, 0, count, Charsets.ISO_8859_1).startsWith("%PDF-"))
        "doc", "xls", "ppt" -> require(prefix.take(8).map { it.toInt() and 255 } == listOf(208, 207, 17, 224, 161, 177, 26, 225))
        "docx", "xlsx", "pptx" -> {
            val part = when (extension) {
                "docx" -> "word/document.xml"
                "xlsx" -> "xl/workbook.xml"
                else -> "ppt/presentation.xml"
            }
            ZipFile(file).use { zip ->
                require(zip.getEntry("[Content_Types].xml") != null && zip.getEntry(part) != null)
            }
        }

        else -> require((0 until count).none { prefix[it].toInt() == 0 })
    }
}
