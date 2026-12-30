package dev.chungjungsoo.gptmobile.presentation.ui.share

import android.content.Intent
import android.net.Uri

internal fun Intent.isAstraShare(): Boolean = action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE

@Suppress("DEPRECATION")
internal fun Intent.readShare(): SharePayload<Uri> {
    if (action == Intent.ACTION_SEND_MULTIPLE) throw MultipleSharedFiles()
    require(action == Intent.ACTION_SEND)
    val streams = mutableListOf<Uri>()
    val text = mutableListOf<String>()
    fun addText(value: Any?) {
        if (value == null) return
        require(value is CharSequence && value.length <= SHARE_TEXT_LIMIT)
        text.add(value.toString())
    }

    fun addUri(uri: Uri) {
        when (uri.scheme?.lowercase()) {
            "http", "https" -> addText(uri.toString())
            "content" -> streams.add(uri)
            else -> throw IllegalArgumentException()
        }
    }

    val bundle = extras
    addText(bundle?.get(Intent.EXTRA_SUBJECT))
    addText(bundle?.get(Intent.EXTRA_TEXT))
    when (val extra = bundle?.get(Intent.EXTRA_STREAM)) {
        null -> Unit
        is Uri -> addUri(extra)
        is List<*> -> {
            if (extra.size > SHARE_ITEM_LIMIT) throw MultipleSharedFiles()
            require(extra.isNotEmpty())
            extra.forEach { addUri(requireNotNull(it as? Uri)) }
        }

        else -> throw IllegalArgumentException()
    }
    clipData?.let { clip ->
        if (clip.itemCount > SHARE_ITEM_LIMIT) throw MultipleSharedFiles()
        for (i in 0 until clip.itemCount) {
            // Never launch nested intents or coerce arbitrary URIs into text.
            val item = clip.getItemAt(i)
            require(item.intent == null)
            addText(item.text)
            item.uri?.let(::addUri)
        }
    }
    data?.let(::addUri)
    val payload = sharePayload(text, streams)
    if (payload.stream != null) require(flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    return payload
}
