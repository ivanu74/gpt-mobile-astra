package dev.chungjungsoo.gptmobile.data.network

import com.sun.net.httpserver.HttpServer
import dev.chungjungsoo.gptmobile.data.agent.AgentDiagnostic
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.provider.OpenAIResponsesEventAssembler
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseFunctionTool
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputTextDeltaEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.repository.validatedFunctionCalls
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAIKeepaliveRecoveryTest {
    private val create = "POST /responses"
    private val cancel = "POST /responses/resp_test/cancel"
    private fun resume(cursor: Int) = "GET /responses/resp_test?stream=true&starting_after=$cursor"

    private val created = sse("""{"type":"response.created","sequence_number":0,"response":{"id":"resp_test","status":"in_progress"}}""")
    private val hello = sse("""{"type":"response.output_text.delta","sequence_number":1,"item_id":"msg_1","output_index":0,"content_index":0,"delta":"Hello"}""")
    private val world = sse("""{"type":"response.output_text.delta","sequence_number":2,"item_id":"msg_1","output_index":0,"content_index":0,"delta":" world"}""")
    private val completed = sse("""{"type":"response.completed","sequence_number":3,"response":{"id":"resp_test","status":"completed"}}""")
    private val numbered = sse("""{"type":"keepalive","sequence_number":100}""")
    private val unnumbered = sse("""{"type":"keepalive"}""")

    @Test
    fun keepalivesCannotHideTextOrCompletionOnAnUninterruptedStream() {
        val stream = created + hello + numbered + world + sse("""{"type":"keepalive","sequence_number":101}""") + completed
        checkReply(create to stream)
    }

    @Test
    fun eofAfterKeepaliveResumesAfterLastStoredEvent() {
        checkReply(create to created + hello + numbered, resume(1) to world + completed)
    }

    @Test
    fun unnumberedKeepaliveDoesNotBlockRecovery() {
        checkReply(create to created + hello + unnumbered, resume(1) to unnumbered + world + completed)
    }

    @Test
    fun resumedKeepalivesNeitherAdvanceTheNextCursorNorDisableDeduplication() {
        checkReply(
            create to created + hello,
            resume(1) to numbered + hello + world + unnumbered,
            resume(2) to world + completed
        )
    }

    @Test
    fun keepalivesAloneDoNotCountAsPartialOutput() {
        val result = stream(create to created + numbered, resume(0) to numbered)
        assertEquals(listOf(create, resume(0), resume(0), cancel), result.requests)
        assertEquals("OPENAI_RESUME_UNAVAILABLE reason=ATTEMPTS_EXHAUSTED cause=EOF attempts=2 partial=false", result.diagnostic)
        assertEquals("resume_unavailable", result.events.filterIsInstance<ResponseErrorEvent>().single().code)
    }

    @Test
    fun numberedKeepaliveCannotSupplyACursorForUnnumberedOutput() {
        val result = stream(create to created + hello.replace("\"sequence_number\":1,", "") + numbered)
        assertEquals(listOf(create, cancel), result.requests)
        assertEquals("OPENAI_RESUME_UNAVAILABLE reason=MISSING_SEQUENCE cause=EOF attempts=0 partial=true", result.diagnostic)
    }

    @Test
    fun replayWithKeepalivesYieldsExactlyOneValidatedCall() {
        val result = functionStream("{}")
        assertEquals(listOf(create, resume(1)), result.requests)
        val assembler = OpenAIResponsesEventAssembler()
        val events = result.events.flatMap(assembler::accept)
        assertEquals(2, events.size)
        assertEquals("{}", (events.first() as ProviderEvent.ToolCall).arguments.toString())
        assertEquals(ProviderEvent.Completed, events.last())
    }

    @Test
    fun keepalivesCannotMaskConflictingArguments() {
        val result = functionStream("""{"changed":true}""")
        assertEquals(listOf(create, resume(1), cancel), result.requests)
        assertEquals("function_arguments_conflict", result.events.filterIsInstance<ResponseErrorEvent>().single().code)
        val assembler = OpenAIResponsesEventAssembler()
        assertTrue(result.events.flatMap(assembler::accept).single() is ProviderEvent.Failed)
    }

    private fun functionStream(arguments: String): Result {
        val done = sse(FunctionCallArgumentsDoneEvent("fc_a", 0, "{}", 1))
        val item = OutputItem("function_call", "fc_a", "call_a", "lookup", arguments)
        return stream(
            create to created + done + unnumbered,
            resume(1) to done + numbered + sse(OutputItemDoneEvent(0, item, 2)) + completed,
            validateCalls = true
        )
    }

    private fun checkReply(vararg routes: Pair<String, String>) {
        val result = stream(*routes)
        assertEquals(routes.map { it.first }, result.requests)
        assertEquals("Hello world", result.events.filterIsInstance<OutputTextDeltaEvent>().joinToString("") { it.delta })
        assertEquals(4, result.events.size)
        assertTrue(result.events.last() is ResponseCompletedEvent)
        assertEquals(null, result.diagnostic)
    }

    private fun sse(json: String) = "data: $json\n\n"

    private fun sse(event: ResponsesStreamEvent) = sse(NetworkClient.openAIJson.encodeToString(ResponsesStreamEvent.serializer(), event))

    private data class Result(val requests: List<String>, val events: List<ResponsesStreamEvent>, val diagnostic: String?)

    private fun stream(vararg routes: Pair<String, String>, validateCalls: Boolean = false): Result {
        val responses = routes.toMap()
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val key = "${exchange.requestMethod} ${exchange.requestURI}"
            requests += key
            exchange.requestBody.use { it.readBytes() }
            // A cursor beyond the last stored event has no events to replay.
            val body = if (key == cancel) """{"status":"cancelled"}""" else responses[key].orEmpty()
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (key == cancel) "application/json" else "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        val network = NetworkClient(CIO)
        server.start()
        try {
            val config = ProviderRequestConfig("http://127.0.0.1:${server.address.port}/", null, resumableReplies = true)
            val tool = ResponseFunctionTool(name = "lookup", description = "test", parameters = buildJsonObject { put("type", "object") })
            val request = ResponsesRequest(model = "gpt-test", input = emptyList(), tools = listOf(tool))
            val diagnostic = AgentDiagnostic()
            val events = runBlocking(Dispatchers.IO + diagnostic) {
                val flow = OpenAIAPIImpl(network).streamResponses(request, 5, config)
                if (validateCalls) flow.validatedFunctionCalls(setOf("lookup")).toList() else flow.toList()
            }
            diagnostic.providerFailed()
            return Result(requests, events, diagnostic.line)
        } finally {
            network().close()
            server.stop(0)
        }
    }
}
