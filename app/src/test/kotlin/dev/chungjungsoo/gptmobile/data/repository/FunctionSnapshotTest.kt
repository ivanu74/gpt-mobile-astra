package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemAddedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseBillingItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FunctionSnapshotTest {
    private val item = OutputItem("function_call", "fc", "call", "write", """{"n":1,"text":"Привет"}""")
    private val snapshot = OutputItemDoneEvent(0, item)
    private val billing = ResponseBillingItem(item.type, item.id, "completed", item.callId, item.name, item.arguments)
    private val completed = ResponseCompletedEvent(ResponseObject("resp", output = listOf(billing)))

    private suspend fun validate(vararg events: ResponsesStreamEvent) = events.asList().asFlow().validatedFunctionCalls(setOf("write")).toList()

    @Test
    fun equivalentFormattingAndEscapesAgreeAndBillingDoesNotRetainArguments() = runTest {
        val done = FunctionCallArgumentsDoneEvent(item.id, 0, """{ "text": "\u041fривет", "n": 1 }""")
        val result = validate(snapshot, done, completed)
        assertEquals(item.arguments, result.filterIsInstance<FunctionCallArgumentsDoneEvent>().single().arguments)
        val retained = (result.last() as ResponseCompletedEvent).response.output.orEmpty().single()
        assertEquals(ResponseBillingItem(item.type, item.id, "completed"), retained)
        for (event in listOf(snapshot, done, completed)) assertFalse(event.toString().contains("ривет"))
    }

    @Test
    fun malformedOrAmbiguousSnapshotsCannotAuthorizeAWritingTool() = runTest {
        for (raw in listOf("", "{", "null", "[]", "{}", """{"n":1.0,"text":"Привет"}""", """{"n":1,"text":"Привет "}""")) {
            val done = FunctionCallArgumentsDoneEvent(item.id, 0, raw)
            val error = validate(snapshot, done, completed).single() as ResponseErrorEvent
            assertFalse(error.message.contains("Привет"))
        }
    }

    @Test
    fun completedMetadataCannotReplaceOrContradictStreamedIdentityAndArguments() = runTest {
        for (other in listOf(billing.copy(name = "other"), billing.copy(callId = "other"), billing.copy(status = "incomplete"), billing.copy(arguments = "{}"))) {
            val end = ResponseCompletedEvent(ResponseObject("resp", output = listOf(other)))
            assertEquals(1, validate(snapshot, end).filterIsInstance<ResponseErrorEvent>().size)
        }
        val added = OutputItemAddedEvent(0, item.copy(arguments = ""))
        assertEquals("function_validation", (validate(added, completed).single() as ResponseErrorEvent).code)
        val incomplete = OutputItemDoneEvent(0, item.copy(status = "incomplete"))
        assertEquals("function_validation", (validate(incomplete, completed).single() as ResponseErrorEvent).code)
    }
}
