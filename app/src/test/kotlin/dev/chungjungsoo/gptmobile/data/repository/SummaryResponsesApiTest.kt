package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.context.CompactProblem
import dev.chungjungsoo.gptmobile.data.context.SummaryFailure
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputTextDeltaEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryResponsesApiTest {
    @Test
    fun missingTerminalEventIsNotASuccessfulSummary() = runBlocking {
        val delta = OutputTextDeltaEvent("id", 0, 0, "partial")
        val terminal = ResponseCompletedEvent(ResponseObject("response", status = "completed"))
        var closed = false
        val api = Proxy.newProxyInstance(OpenAIAPI::class.java.classLoader, arrayOf(OpenAIAPI::class.java)) { _, method, _ ->
            check(method.name == "streamResponses")
            if (closed) flowOf(delta, terminal) else flowOf(delta)
        } as OpenAIAPI
        val summary = SummaryResponsesApi(api)
        val request = ResponsesRequest("test", emptyList())
        val config = ProviderRequestConfig("https://example.invalid/", null)
        val failure = runCatching { summary.streamResponses(request, 10, config).toList() }.exceptionOrNull()
        assertEquals(CompactProblem.SUMMARY_INCOMPLETE, (failure as SummaryFailure).problem)
        closed = true
        assertEquals(terminal, summary.streamResponses(request, 10, config).toList().last())
    }

    @Test
    fun collectsUsageAndRejectsMissingCompletion() = runBlocking {
        val text = ProviderEvent.TextDelta("summary")
        val usage = ProviderEvent.Usage(1000, 50)
        assertFalse(flowOf<ProviderEvent>(text, usage).collectSummary().completed)
        val generated = flowOf<ProviderEvent>(text, usage, ProviderEvent.Completed).collectSummary()
        assertTrue(generated.completed)
        assertEquals(50, generated.outputTokens)
    }
}
