package dev.chungjungsoo.gptmobile.data.network

import com.sun.net.httpserver.HttpServer
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.provider.OpenAIResponsesEventAssembler
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseFunctionTool
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.repository.validatedFunctionCalls
import io.ktor.client.engine.cio.CIO
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeFully
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Utf8FunctionStreamTest {
    private val tool = "mcp__github__create_or_update_file"

    @Test
    fun readLineKeepsSplitCodePointsInLongSseLines() = runTest {
        // Force a suspended read between writes. TCP chunks alone can be coalesced.
        for (kib in listOf(4, 8, 16, 20, 21, 32, 64, 128, 256, 512)) {
            val prefix = "data: {\"content\":\"" + "a".repeat(kib * 1024)
            for (symbol in listOf("Я", "界", "😀")) {
                val line = "$prefix$symbol конец\"}"
                val bytes = "$line\r\n".encodeToByteArray()
                for (offset in 1 until symbol.encodeToByteArray().size) {
                    val cut = prefix.length + offset
                    val channel = ByteChannel()
                    channel.writeFully(bytes.copyOfRange(0, cut))
                    channel.flush()
                    val reading = async(start = CoroutineStart.UNDISPATCHED) { channel.readLine() }
                    assertFalse(reading.isCompleted)
                    channel.writeFully(bytes.copyOfRange(cut, bytes.size))
                    channel.flushAndClose()
                    assertTrue("$kib KiB, $symbol split after $offset", line == reading.await())
                }
            }
        }
    }

    @Test
    fun bothResponsesModesDeliverExactlyOneIntactLargeWriteOrRejectRealDifferences() {
        val content = "println(\"Привет, мир! 😀 \\\\ путь\")\r\n".repeat(1800)
        val arguments = buildJsonObject {
            put("path", "Example.kt")
            put("content", content)
            put("branch", "test")
        }
        assertTrue(arguments.toString().encodeToByteArray().size > 64 * 1024)
        val encoded = JsonPrimitive(arguments.toString())
        for (conflict in listOf(false, true)) {
            val last = if (conflict) JsonPrimitive(arguments.toString().replaceFirst("Привет", "Привет".replace('е', 'и'))) else encoded
            val item = """{"type":"function_call","id":"fc","call_id":"call","name":"$tool","status":"completed","arguments":$encoded}"""
            val finalItem = item.replace(encoded.toString(), last.toString())
            val data = listOf(
                """{"type":"response.created","sequence_number":0,"response":{"id":"resp_test"}}""",
                """{"type":"response.function_call_arguments.done","item_id":"fc","output_index":0,"arguments":$encoded,"sequence_number":1}""",
                """{"type":"response.output_item.done","output_index":0,"item":$item,"sequence_number":2}""",
                """{"type":"response.completed","sequence_number":3,"response":{"id":"resp_test","status":"completed","output":[$finalItem]}}"""
            ).joinToString("") { "data: $it\n\n" }
            for (resume in listOf(false, true)) {
                val result = readStream(data, resume)
                if (conflict) {
                    assertTrue(result.single() is ProviderEvent.Failed)
                } else {
                    assertEquals(2, result.size)
                    val call = result.first() as ProviderEvent.ToolCall
                    assertEquals(tool, call.name)
                    assertTrue(arguments == call.arguments)
                    assertEquals(ProviderEvent.Completed, result.last())
                }
            }
        }
    }

    private fun readStream(data: String, resume: Boolean): List<ProviderEvent> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val network = NetworkClient(CIO)
        val calls = AtomicInteger()
        val bytes = data.encodeToByteArray()
        server.createContext("/") { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { output ->
                for (i in bytes.indices step 4093) {
                    output.write(bytes, i, minOf(4093, bytes.size - i))
                    output.flush()
                }
            }
        }
        server.start()
        try {
            val config = ProviderRequestConfig("http://127.0.0.1:${server.address.port}/", null, resumableReplies = resume)
            val definition = ResponseFunctionTool(name = tool, description = "test", parameters = buildJsonObject { put("type", "object") })
            val request = ResponsesRequest(model = "test", input = emptyList(), tools = listOf(definition))
            val events = runBlocking(Dispatchers.IO) {
                OpenAIAPIImpl(network).streamResponses(request, 10, config).validatedFunctionCalls(setOf(tool)).toList()
            }
            assertEquals(1, calls.get())
            return events.flatMap(OpenAIResponsesEventAssembler()::accept)
        } finally {
            network().close()
            server.stop(0)
        }
    }
}
