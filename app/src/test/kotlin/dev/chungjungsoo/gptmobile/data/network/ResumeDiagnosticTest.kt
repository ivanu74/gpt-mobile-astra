package dev.chungjungsoo.gptmobile.data.network

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.sun.net.httpserver.HttpServer
import dev.chungjungsoo.gptmobile.data.agent.AgentDiagnostic
import dev.chungjungsoo.gptmobile.data.agent.AgentProviderSession
import dev.chungjungsoo.gptmobile.data.agent.AgentRunEvent
import dev.chungjungsoo.gptmobile.data.agent.AgentRunner
import dev.chungjungsoo.gptmobile.data.agent.AgentToolDefinition
import dev.chungjungsoo.gptmobile.data.agent.AgentToolExchange
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.collectGenerationOutcome
import dev.chungjungsoo.gptmobile.data.agent.provider.OpenAIResponsesEventAssembler
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.repository.ToolErrorLog
import dev.chungjungsoo.gptmobile.util.ApiStateFlowOutcome
import io.ktor.client.engine.cio.CIO
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResumeDiagnosticTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val created = """data: {"type":"response.created","sequence_number":0,"response":{"id":"resp_private","status":"in_progress"}}""" + "\n\n"
    private val delta = """data: {"type":"response.output_text.delta","sequence_number":1,"item_id":"msg_private","output_index":0,"content_index":0,"delta":"private text"}""" + "\n\n"
    private val completed = """data: {"type":"response.completed","sequence_number":2,"response":{"id":"resp_private","status":"completed"}}""" + "\n\n"

    @Test
    fun exhaustedResumeRecordsOneEntryWithoutRecreatingTheResponse() {
        checkStream(created + delta, "", "OPENAI_RESUME_UNAVAILABLE reason=ATTEMPTS_EXHAUSTED cause=EOF attempts=2 partial=true", 2)
    }

    @Test
    fun missingSequenceDoesNotStartAnotherRequest() {
        val withoutCursor = delta.replace("\"sequence_number\":1,", "")
        checkStream(created + withoutCursor, "", "OPENAI_RESUME_UNAVAILABLE reason=MISSING_SEQUENCE cause=EOF attempts=0 partial=true", 0)
    }

    @Test
    fun recoveredStreamDoesNotPolluteTheLog() {
        checkStream(created + delta, completed, null, 1)
    }

    @Test
    fun httpRejectionStoresStatusButNotBody() {
        checkStream("""{"error":{"message":"private failure"}}""", "", "GENERATION_HTTP status=401", 0, 401)
    }

    private fun checkStream(post: String, resume: String, expected: String?, gets: Int, status: Int = 200) = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        val network = NetworkClient(CIO)
        val job = Job()
        server.createContext("/") { exchange ->
            requests += "${exchange.requestMethod} ${exchange.requestURI.path}"
            exchange.requestBody.use { it.readBytes() }
            val cancel = exchange.requestURI.path.endsWith("/cancel")
            val body = when {
                cancel -> """{"status":"cancelled"}"""
                exchange.requestMethod == "GET" -> resume
                else -> post
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (cancel || status != 200) "application/json" else "text/event-stream")
            exchange.sendResponseHeaders(if (cancel) 200 else status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val log = ToolErrorLog(
                PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                    File(folder.root, "agent.preferences_pb")
                }
            )
            val config = ProviderRequestConfig("http://127.0.0.1:${server.address.port}/", "private-token", resumableReplies = true)
            val request = ResponsesRequest(model = "gpt-test", input = emptyList())
            val session = object : AgentProviderSession {
                override fun streamRound(tools: List<AgentToolDefinition>, exchanges: List<AgentToolExchange>) = flow<ProviderEvent> {
                    val assembler = OpenAIResponsesEventAssembler()
                    OpenAIAPIImpl(network).streamResponses(request, 5, config).collect { event ->
                        assembler.accept(event).forEach { emit(it) }
                    }
                }
            }
            val diagnostic = AgentDiagnostic()
            val outcome = collectGenerationOutcome(timeoutMessage = "timeout", diagnostic = diagnostic) {
                val events = AgentRunner().run(session, emptyList()).toList()
                when (val last = (events.last() as AgentRunEvent.Provider).event) {
                    is ProviderEvent.Failed -> ApiStateFlowOutcome.Failed("stopped")
                    ProviderEvent.Completed -> ApiStateFlowOutcome.Completed
                    else -> error("Unexpected terminal event: $last")
                }
            }
            if (outcome is ApiStateFlowOutcome.Failed) log.recordAgent(diagnostic)
            val entries = checkNotNull(log.entries.first())
            if (expected == null) {
                assertEquals(ApiStateFlowOutcome.Completed, outcome)
                assertTrue(entries.isEmpty())
            } else {
                val line = entries.single()
                assertTrue(line.endsWith(expected))
                assertFalse(line.contains("private"))
                assertTrue(line.length <= 512)
            }
            assertEquals(1, requests.count { it == "POST /responses" })
            assertEquals(gets, requests.count { it.startsWith("GET ") })
        } finally {
            job.cancelAndJoin()
            network().close()
            server.stop(0)
        }
    }
}
