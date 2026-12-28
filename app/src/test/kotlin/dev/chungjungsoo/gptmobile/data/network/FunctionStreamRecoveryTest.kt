package dev.chungjungsoo.gptmobile.data.network

import com.sun.net.httpserver.HttpServer
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.provider.OpenAIResponsesEventAssembler
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseFunctionTool
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseBillingItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.repository.validatedFunctionCalls
import io.ktor.client.engine.cio.CIO
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FunctionStreamRecoveryTest {
    private val request = ResponsesRequest(
        model = "gpt-test",
        input = emptyList(),
        tools = listOf(ResponseFunctionTool(name = "push_files", description = "test", parameters = buildJsonObject { put("type", "object") }))
    )
    private val created = """data: {"type":"response.created","sequence_number":0,"response":{"id":"resp_test"}}""" + "\n\n"
    private val first = OutputItem("function_call", "fc_a", "call_a", "push_files", "{}")
    private val done = FunctionCallArgumentsDoneEvent(first.id, 0, "{}", 1)
    private val changed = first.copy(arguments = """{"private_key":"private_value"}""")

    @Test
    fun conflictingDoneEventsStopBothModesWithoutResumeOrPartialBatch() {
        val second = first.copy(id = "fc_b", callId = "call_b")
        val post = created + sse(done, OutputItemDoneEvent(1, second, 2), OutputItemDoneEvent(0, changed, 3), end(changed, second))
        for (resume in listOf(false, true)) {
            withStream(post, resume) { events, requests ->
                val notes = mutableListOf<String>()
                val result = events.validatedFunctionCalls(setOf("push_files")) {
                    notes.add(it.diagnostic)
                    "localized conflict"
                }.toList()
                val failure = result.filterIsInstance<ResponseErrorEvent>().single()
                assertEquals("function_arguments_conflict", failure.code)
                assertEquals("localized conflict", failure.message)
                val assembler = OpenAIResponsesEventAssembler()
                assertTrue(result.flatMap(assembler::accept).single() is ProviderEvent.Failed)
                val diagnostic = notes.single()
                assertTrue(diagnostic.contains("arguments.done"))
                assertTrue(diagnostic.contains("item.done"))
                assertTrue(diagnostic.contains("sequence=3"))
                assertFalse(diagnostic.contains("private"))
                assertEquals(listOf("POST /responses") + if (resume) listOf("POST /responses/resp_test/cancel") else emptyList(), requests)
            }
        }
    }

    @Test
    fun completedResponseCanVetoButCannotTriggerResumeOrCancel() {
        withStream(created + sse(done, OutputItemDoneEvent(0, first, 2), end(changed)), true) { events, requests ->
            val result = events.validatedFunctionCalls(setOf("push_files")).toList()
            assertEquals("function_arguments_conflict", result.filterIsInstance<ResponseErrorEvent>().single().code)
            assertFalse(result.any { it is ResponseCompletedEvent || it is FunctionCallArgumentsDoneEvent })
            assertEquals(listOf("POST /responses"), requests)
        }
    }

    @Test
    fun disconnectAndReplayKeepExactlyOneLargeMultifileCall() {
        val source = "println(\"Привет \\\\ мир\")\n".repeat(500)
        val file = buildJsonObject {
            put("path", "Example.kt")
            put("content", source)
        }
        val arguments = """{"files":[$file,{"path":"a.md","content":"😀"}],"branch":"test"}"""
        val item = first.copy(arguments = arguments)
        val snapshot = done.copy(arguments = arguments)
        val get = sse(snapshot, snapshot.copy(sequence = 2), OutputItemDoneEvent(0, item, 3), end(item))
        withStream(created + sse(snapshot), true, get) { events, requests ->
            val assembler = OpenAIResponsesEventAssembler()
            val result = events.validatedFunctionCalls(setOf("push_files")).toList().flatMap(assembler::accept)
            assertEquals(2, result.size)
            assertEquals(arguments, (result.first() as ProviderEvent.ToolCall).arguments.toString())
            assertEquals(ProviderEvent.Completed, result.last())
            assertEquals(listOf("POST /responses", "GET /responses/resp_test?stream=true&starting_after=1"), requests)
        }
    }

    @Test
    fun resumedConflictStopsAtFirstGetAndIdentifiesBothAttempts() {
        val get = sse(OutputItemDoneEvent(0, changed, 2), end(changed))
        withStream(created + sse(done), true, get) { events, requests ->
            val result = events.validatedFunctionCalls(setOf("push_files")) { it.diagnostic }.toList()
            val diagnostic = result.filterIsInstance<ResponseErrorEvent>().single().message
            assertTrue(diagnostic.contains("attempt=0"))
            assertTrue(diagnostic.contains("attempt=1"))
            assertFalse(diagnostic.contains("private"))
            assertEquals(1, requests.count { it.startsWith("GET") })
            assertEquals("POST /responses/resp_test/cancel", requests.last())
        }
    }

    @Test
    fun collectorFailuresIncludingIoAndCancellationAreNeverTransportRetries() {
        for (cause in listOf(IOException("sink"), IllegalStateException("sink"), CancellationException("stop"))) {
            withStream(created + sse(done), true) { events, requests ->
                var count = 0
                val caught = runCatching {
                    events.collect {
                        count++
                        throw cause
                    }
                }.exceptionOrNull()
                assertSame(cause, caught)
                assertEquals(1, count)
                assertEquals(listOf("POST /responses", "POST /responses/resp_test/cancel"), requests)
            }
        }
    }

    private fun end(vararg items: OutputItem) = ResponseCompletedEvent(
        ResponseObject(
            id = "resp_test",
            status = "completed",
            output = items.map { ResponseBillingItem(it.type, it.id, "completed", it.callId, it.name, it.arguments) }
        ),
        sequence = 4
    )

    private fun sse(vararg events: ResponsesStreamEvent) = events.joinToString("") {
        "data: ${NetworkClient.openAIJson.encodeToString(ResponsesStreamEvent.serializer(), it)}\n\n"
    }

    private fun withStream(
        post: String,
        resume: Boolean,
        get: String = "",
        check: suspend (Flow<ResponsesStreamEvent>, List<String>) -> Unit
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        val network = NetworkClient(CIO)
        server.createContext("/") { exchange ->
            requests += "${exchange.requestMethod} ${exchange.requestURI}"
            exchange.requestBody.use { it.readBytes() }
            val cancel = exchange.requestURI.path.endsWith("/cancel")
            val data = when {
                cancel -> """{"status":"cancelled"}"""
                exchange.requestMethod == "GET" -> get
                else -> post
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (cancel) "application/json" else "text/event-stream")
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
        }
        server.start()
        try {
            val config = ProviderRequestConfig("http://127.0.0.1:${server.address.port}/", null, resumableReplies = resume)
            // Same dispatcher as the transport: no intervening buffer to hide collector exceptions.
            runBlocking(Dispatchers.IO) {
                check(OpenAIAPIImpl(network).streamResponses(request, 5, config), requests)
            }
        } finally {
            network().close()
            server.stop(0)
        }
    }
}
