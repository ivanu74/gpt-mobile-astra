package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.provider.OpenAIResponsesEventAssembler
import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDeltaEvent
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
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidatedFunctionCallsTest {
    private val first = OutputItem("function_call", "fc_a", "call_a", "read", "{}")
    private val second = first.copy(id = "fc_b", callId = "call_b", arguments = """{"n":2}""")
    private val added = OutputItemAddedEvent(0, first.copy(arguments = ""))
    private val done = FunctionCallArgumentsDoneEvent(first.id, 0, "{}")
    private val finalItem = OutputItemDoneEvent(0, first)
    private val completed = ResponseCompletedEvent(ResponseObject(id = "resp"))

    private suspend fun assemble(vararg events: ResponsesStreamEvent): List<ProviderEvent> {
        val assembler = OpenAIResponsesEventAssembler()
        val output = mutableListOf<ProviderEvent>()
        events.asList().asFlow().validatedFunctionCalls(setOf("read"))
            .catch { error ->
                if (error !is IllegalStateException) throw error
                emit(ResponseErrorEvent(message = error.message.orEmpty()))
            }.collect { output.addAll(assembler.accept(it)) }
        return output
    }

    @Test
    fun replayEmitsOneCallAndCompletesOnce() = runTest {
        val result = assemble(added, done, done, added, finalItem, finalItem, completed, completed)
        assertEquals(listOf("call_a"), result.filterIsInstance<ProviderEvent.ToolCall>().map { it.callId })
        assertEquals(ProviderEvent.Completed, result.last())
        assertEquals(2, result.size)
    }

    @Test
    fun missingAddedAndInterleavedCallsUseMatchingFinalItems() = runTest {
        val items = listOf(first, second).map { ResponseBillingItem(it.type, it.id, "completed") }
        val end = ResponseCompletedEvent(ResponseObject(id = "resp", output = items))
        val result = assemble(done, OutputItemDoneEvent(1, second), finalItem, end)
        val calls = result.filterIsInstance<ProviderEvent.ToolCall>()
        assertEquals(listOf("call_a", "call_b"), calls.map { it.callId })
        assertEquals(second.arguments, calls.last().arguments.toString())
        assertEquals(ProviderEvent.Completed, result.last())
    }

    @Test
    fun invalidOrInterruptedBatchesNeverReachTools() = runTest {
        val duplicate = OutputItemDoneEvent(1, second.copy(callId = first.callId))
        val mismatch = ResponseCompletedEvent(ResponseObject(id = "resp", output = emptyList()))
        for (result in listOf(
            assemble(added, done),
            assemble(done, completed),
            assemble(added, FunctionCallArgumentsDeltaEvent(first.id, 0, "{}"), completed),
            assemble(finalItem, duplicate, completed),
            assemble(finalItem, done.copy(arguments = "{\"x\":1}"), completed),
            assemble(finalItem, done.copy(outputIndex = 1), completed),
            assemble(finalItem, done.copy(itemId = "other"), completed),
            assemble(finalItem, mismatch),
            assemble(finalItem, ResponseErrorEvent(message = "offline")),
            assemble(OutputItemDoneEvent(0, first.copy(name = "write")), completed),
            assemble(added, done.copy(arguments = "[1]"), completed)
        )) {
            assertTrue(result.single() is ProviderEvent.Failed)
        }
    }
}
