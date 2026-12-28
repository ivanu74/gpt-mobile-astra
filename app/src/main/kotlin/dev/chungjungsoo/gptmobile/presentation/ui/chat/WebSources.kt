package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.database.entity.AssistantTimelineItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.WebCitation
import java.net.URI

internal data class AnswerLinks(val markdown: String, val sources: List<WebCitation>)

@Composable
internal fun answerLinks(text: String, timeline: List<AssistantTimelineItem>): AnswerLinks = remember(text, timeline) {
    formatAnswerLinks(text, timeline.flatMap { it.citations })
}

// Only decorate the display copy. Revalidate saved URLs before rendering either link type.
internal fun formatAnswerLinks(text: String, citations: List<WebCitation>): AnswerLinks {
    if (citations.isEmpty()) return AnswerLinks(text, emptyList())
    val links = citations.filter {
        it.start >= 0 && it.end > it.start && it.end <= text.length &&
            (it.end == text.length || !text[it.end].isLowSurrogate()) && safeSource(it.url)
    }.distinctBy { it.url to it.end }.sortedBy { it.end }
    val sources = links.distinctBy { it.url }
    val numbers = sources.mapIndexed { index, source -> source.url to index + 1 }.toMap()
    val rendered = buildString {
        var cursor = 0
        for (link in links) {
            append(text, cursor, link.end)
            cursor = link.end
            val destination = URI(link.url).toASCIIString().replace("(", "%28").replace(")", "%29")
            append(" [【${numbers.getValue(link.url)}】]($destination)")
        }
        append(text, cursor, text.length)
    }
    return AnswerLinks(rendered, sources)
}

private fun safeSource(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null && uri.rawUserInfo == null
}

@Composable
internal fun WebSources(links: AnswerLinks, searching: Boolean) {
    if (!searching && links.sources.isEmpty()) return
    val handler = LocalUriHandler.current
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        if (searching) {
            Text(
                stringResource(R.string.astra_searching_web),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (links.sources.isNotEmpty()) {
            Text(stringResource(R.string.astra_web_sources), style = MaterialTheme.typography.titleSmall)
        }
        links.sources.forEachIndexed { index, source ->
            TextButton(onClick = {
                runCatching { handler.openUri(source.url) }.onFailure {
                    Toast.makeText(context, R.string.astra_source_open_failed, Toast.LENGTH_SHORT).show()
                }
            }) {
                val host = URI(source.url).host
                val label = if (source.title == host) host else "$host · ${source.title}"
                Text("${index + 1}. $label", maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
