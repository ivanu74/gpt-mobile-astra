package dev.chungjungsoo.gptmobile.data.agent

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentToolCeilingTest {
    @Test
    fun defaultAllowsExactly128CallsButRejects129AsOneBatch() = runTest {
        checkBatches(listOf(128), 128, ProviderEvent.Completed)
        checkBatches(listOf(129), 0, ProviderEvent.Failed("Agent stopped before exceeding 128 tool calls."))
    }

    @Test
    fun defaultCountsEarlierRoundsAndRejectsTheWholeExcessBatch() = runTest {
        checkBatches(listOf(127, 1), 128, ProviderEvent.Completed)
        checkBatches(listOf(127, 2), 127, ProviderEvent.Failed("Agent stopped before exceeding 128 tool calls."))
    }

    private suspend fun checkBatches(batches: List<Int>, expected: Int, terminal: ProviderEvent) {
        val args = JsonObject(emptyMap())
        val executed = mutableListOf<String>()
        val tool = object : AgentTool {
            override val definition = AgentToolDefinition("lookup", "Read", args)

            override suspend fun execute(callId: String, arguments: JsonObject): AgentToolResult {
                executed.add(callId)
                return AgentToolResult(callId, ToolResultContent.Text("ok"), false)
            }
        }
        val session = object : AgentProviderSession {
            override fun streamRound(tools: List<AgentToolDefinition>, exchanges: List<AgentToolExchange>) = flow<ProviderEvent> {
                val round = exchanges.size
                repeat(batches.getOrNull(round) ?: 0) { index ->
                    emit(ProviderEvent.ToolCall("${round}_$index", "lookup", args))
                }
                emit(ProviderEvent.Completed)
            }
        }
        val events = AgentRunner().run(session, listOf(tool)).toList()
        assertEquals(expected, executed.size)
        assertEquals(expected, events.filterIsInstance<AgentRunEvent.ToolStarted>().size)
        assertEquals(AgentRunEvent.Provider(terminal), events.last())
    }
}
