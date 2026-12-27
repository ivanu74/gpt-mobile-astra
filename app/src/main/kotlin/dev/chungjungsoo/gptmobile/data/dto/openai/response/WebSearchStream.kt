package dev.chungjungsoo.gptmobile.data.dto.openai.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
@SerialName("response.web_search_call.in_progress")
data class SearchStarted(@SerialName("item_id") val itemId: String) : ResponsesStreamEvent()

@Serializable
@SerialName("response.web_search_call.searching")
data class SearchRunning(@SerialName("item_id") val itemId: String) : ResponsesStreamEvent()

@Serializable
@SerialName("response.web_search_call.completed")
data class SearchFinished(@SerialName("item_id") val itemId: String) : ResponsesStreamEvent()

@Serializable
@SerialName("response.output_text.annotation.added")
data class OutputAnnotationAdded(
    @SerialName("item_id") val itemId: String,
    @SerialName("content_index") val contentIndex: Int,
    val annotation: JsonElement
) : ResponsesStreamEvent()

// One instance per Responses round. Never add presentation markup to replay text.
internal class WebSearchStream {
    private data class Part(val id: String, val index: Int)

    private val active = mutableSetOf<String>()
    private val finished = mutableSetOf<String>()
    private val starts = mutableMapOf<Part, Int>()
    private val lengths = mutableMapOf<Part, Int>()
    private val annotations = mutableMapOf<Part, MutableSet<WebCitation>>()
    private var length = 0

    val searching: Boolean get() = active.isNotEmpty()

    fun accept(event: ResponsesStreamEvent) {
        when (event) {
            is SearchStarted -> start(event.itemId)
            is SearchRunning -> start(event.itemId)
            is SearchFinished -> finish(event.itemId)
            is OutputItemAddedEvent -> if (event.item.type == "web_search_call") start(event.item.id)
            is OutputItemDoneEvent -> if (event.item.type == "web_search_call") finish(event.item.id)
            is OutputTextDeltaEvent -> {
                val key = Part(event.itemId, event.contentIndex)
                starts.putIfAbsent(key, length)
                lengths[key] = lengths.getOrDefault(key, 0) + event.delta.length
                length += event.delta.length
            }

            is OutputAnnotationAdded -> {
                val key = Part(event.itemId, event.contentIndex)
                annotations.getOrPut(key) { linkedSetOf() }.addAll(parseWebCitations(listOf(event.annotation)))
            }

            is ResponseCompletedEvent, is ResponseFailedEvent, is ResponseErrorEvent -> active.clear()
            else -> Unit
        }
    }

    fun citations(): List<WebCitation> = annotations.flatMap { (key, links) ->
        val offset = starts[key] ?: return@flatMap emptyList<WebCitation>()
        links.filter { it.end <= lengths.getValue(key) }.map {
            it.copy(start = offset + it.start, end = offset + it.end)
        }
    }.distinctBy { Triple(it.url, it.start, it.end) }.sortedBy { it.start }

    private fun start(id: String) {
        if (id !in finished) active.add(id)
    }

    private fun finish(id: String) {
        finished.add(id)
        active.remove(id)
    }
}
