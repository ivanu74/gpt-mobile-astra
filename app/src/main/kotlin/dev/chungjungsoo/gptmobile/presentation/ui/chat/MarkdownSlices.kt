package dev.chungjungsoo.gptmobile.presentation.ui.chat

private val fenceStart = Regex(" {0,3}(`{3,}|~{3,})(.*)")

/** Display slices only. Never replace the stored message or clipboard source. */
internal fun markdownSlices(text: String): List<String> = buildList {
    val body = StringBuilder()
    var breaks = 0
    var marker = ""
    var opening = ""

    fun flush() {
        if (body.isNotBlank()) {
            val slice = if (marker.isEmpty()) body.toString() else "$opening\n$body\n$marker"
            check(fitsDirectTextField(slice))
            add(slice)
        }
        body.clear()
        breaks = 0
    }

    fun appendLinePart(line: String) {
        val limit = DIRECT_FIELD_MAX_CHARS - opening.length - marker.length - 2
        var offset = 0
        if (body.isNotEmpty() && (body.length + 1 + line.length > limit || breaks >= DIRECT_FIELD_MAX_NEWLINES - 2)) {
            flush()
        }
        if (body.isNotEmpty()) {
            body.append('\n')
            breaks++
        }
        while (line.length - offset > limit) {
            var end = offset + limit
            if (line[end - 1].isHighSurrogate()) end--
            body.append(line, offset, end)
            flush()
            offset = end
        }
        body.append(line, offset, line.length)
    }

    for (line in text.lineSequence()) {
        if (marker.isNotEmpty()) {
            val trimmed = line.trim()
            if (line.takeWhile { it == ' ' }.length <= 3 && trimmed.length >= marker.length && trimmed.all { it == marker.first() }) {
                flush()
                marker = ""
                opening = ""
            } else {
                appendLinePart(line)
            }
            continue
        }
        val match = fenceStart.matchEntire(line)
        if (match != null && (match.groupValues[1].first() != '`' || '`' !in match.groupValues[2])) {
            flush()
            marker = match.groupValues[1].take(128)
            opening = marker + match.groupValues[2].trim().take(80)
        } else if (line.isBlank() && (body.length >= 1800 || breaks >= 18)) {
            flush()
        } else {
            appendLinePart(line)
        }
    }
    flush()
}
