package dev.chungjungsoo.gptmobile.data.dto.openai.response

import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchStreamTest {
    private val stream = WebSearchStream()

    private fun receive(data: String) {
        stream.accept(NetworkClient.openAIJson.decodeFromString(ResponsesStreamEvent.serializer(), data))
    }

    @Test
    fun overlappingSearchesAndReplayedEvents() {
        fun search(id: String, phase: String) {
            receive("""{"type":"response.web_search_call.$phase","item_id":"$id","output_index":1,"sequence_number":4}""")
        }
        search("a", "in_progress")
        search("b", "searching")
        search("a", "completed")
        assertTrue(stream.searching)
        search("b", "completed")
        search("a", "searching")
        assertFalse(stream.searching)
        search("c", "searching")
        stream.accept(ResponseErrorEvent(message = "timeout"))
        assertFalse(stream.searching)
    }

    @Test
    fun annotationsAreRelativeToTheirPartAndNeverExtendIntoLaterText() {
        stream.accept(OutputTextDeltaEvent("m", 1, 0, "Intro "))
        val event = """{"type":"response.output_text.annotation.added","item_id":"m","content_index":1,"annotation":{"type":"url_citation","url":"https://example.org","start_index":0,"end_index":4}}"""
        receive(event)
        receive(event)
        receive(event.replace(":4}", ":5}"))
        assertTrue(stream.citations().isEmpty())
        stream.accept(OutputTextDeltaEvent("m", 1, 1, "ne"))
        stream.accept(OutputTextDeltaEvent("m", 1, 1, "ws"))
        stream.accept(OutputTextDeltaEvent("next", 2, 0, " more"))
        assertEquals(listOf(WebCitation("https://example.org", "example.org", 6, 10)), stream.citations())
    }
}
