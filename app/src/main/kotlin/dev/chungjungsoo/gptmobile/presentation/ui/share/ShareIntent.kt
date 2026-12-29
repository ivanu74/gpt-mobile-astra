package dev.chungjungsoo.gptmobile.presentation.ui.share

import android.content.Intent
import android.net.Uri

internal fun Intent.isAstraShare(): Boolean = action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE

@Suppress("DEPRECATION")
internal fun Intent.readShare(): SharePayload<Uri> {
    require(isAstraShare())
    val streams = mutableListOf<Uri>()
    val text = mutableListOf<String>()
    fun addText(value: Any?) {
        if (value == null) return
        require(value is CharSequence && value.length <= SHARE_TEXT_LIMIT)
        text.add(value.toString())
    }

    val bundle = extras
    when (val value = bundle?.get(Intent.EXTRA_TEXT)) {
        is List<*> -> {
            require(value.size <= SHARE_FILE_LIMIT)
            value.forEach(::addText)
        }

        else -> addText(value)
    }
    when (val extra = bundle?.get(Intent.EXTRA_STREAM)) {
        null -> Unit
        is Uri -> streams.add(extra)
        is List<*> -> {
            require(extra.size <= SHARE_FILE_LIMIT)
            extra.forEach { streams.add(it as Uri) }
        }

        else -> throw IllegalArgumentException()
    }
    clipData?.let { clip ->
        require(clip.itemCount <= SHARE_FILE_LIMIT)
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            // Do not coerce arbitrary URIs to text or launch nested intents.
            addText(item.text)
            item.uri?.let { uri ->
                if (uri.scheme == "http" || uri.scheme == "https") addText(uri.toString()) else streams.add(uri)
            }
        }
    }
    return sharePayload(getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(), text, streams)
}
