package dev.chungjungsoo.gptmobile.data.dto.openai.response

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchLifecycleTest {
    @Test
    fun outputItemAndSearchEventsShareTheSameCallId() {
        val stream = WebSearchStream()
        val item = OutputItem(type = "web_search_call", id = "ws_1")
        stream.accept(OutputItemAddedEvent(0, item))
        assertTrue(stream.searching)
        stream.accept(SearchRunning(item.id))
        stream.accept(OutputItemDoneEvent(0, item))
        assertFalse(stream.searching)
        stream.accept(OutputItemAddedEvent(0, item))
        assertFalse(stream.searching)
    }

    @Test
    fun terminalResponsesClearSearchEvenWithoutCallCompletion() {
        val response = ResponseObject(id = "resp_1")
        for (terminal in listOf(ResponseCompletedEvent(response), ResponseFailedEvent(response))) {
            val stream = WebSearchStream()
            stream.accept(SearchStarted("ws_1"))
            stream.accept(SearchStarted("ws_2"))
            assertTrue(stream.searching)
            stream.accept(terminal)
            assertFalse(stream.searching)
        }
    }
}
