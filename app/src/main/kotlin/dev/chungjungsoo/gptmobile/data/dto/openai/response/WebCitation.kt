package dev.chungjungsoo.gptmobile.data.dto.openai.response

import java.net.URI
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

@kotlinx.serialization.Serializable
data class WebCitation(val url: String, val title: String, val start: Int, val end: Int)

// Offsets refer to the original output part, before Markdown rendering.
internal fun parseWebCitations(annotations: List<JsonElement>): List<WebCitation> = annotations.mapNotNull { element ->
    val fields = element as? JsonObject ?: return@mapNotNull null
    if (fields.stringField("type") != "url_citation") return@mapNotNull null
    val url = fields.stringField("url") ?: return@mapNotNull null
    val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
    val host = uri.host ?: return@mapNotNull null
    if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.rawUserInfo != null) return@mapNotNull null
    val start = fields.indexField("start_index") ?: return@mapNotNull null
    val end = fields.indexField("end_index") ?: return@mapNotNull null
    if (start < 0 || end <= start) return@mapNotNull null
    val title = fields.stringField("title")?.trim()?.takeIf { it.isNotEmpty() } ?: host
    WebCitation(url, title, start, end)
}.distinctBy { Triple(it.url, it.start, it.end) }.sortedBy { it.start }

private fun JsonObject.stringField(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.indexField(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
