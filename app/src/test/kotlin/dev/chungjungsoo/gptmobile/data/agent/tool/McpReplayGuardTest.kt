package dev.chungjungsoo.gptmobile.data.agent.tool

import dev.chungjungsoo.gptmobile.data.agent.AgentProviderSession
import dev.chungjungsoo.gptmobile.data.agent.AgentRunEvent
import dev.chungjungsoo.gptmobile.data.agent.AgentRunner
import dev.chungjungsoo.gptmobile.data.agent.AgentTool
import dev.chungjungsoo.gptmobile.data.agent.AgentToolDefinition
import dev.chungjungsoo.gptmobile.data.agent.AgentToolExchange
import dev.chungjungsoo.gptmobile.data.agent.AgentToolResult
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.ToolResultContent
import dev.chungjungsoo.gptmobile.data.context.CompactionEngine
import dev.chungjungsoo.gptmobile.data.context.ConversationTurn
import dev.chungjungsoo.gptmobile.data.context.LiveCompaction
import dev.chungjungsoo.gptmobile.data.context.PreparedContext
import dev.chungjungsoo.gptmobile.data.context.TextContextCompactor
import dev.chungjungsoo.gptmobile.data.context.TokenBudget
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpReplayGuardTest {
    private val guard = McpReplayGuard("verify remote state", strictIds = true)
    private val executions = AtomicInteger()
    private val args = Json.parseToJsonElement("""{"owner":"a","repo":"b","path":"A.kt","content":"private-source"}""").jsonObject

    private fun fixture(name: String = "create_or_update_file", server: String = "one", fail: Boolean = false): ResolvedAgentTool {
        val modelName = "mcp__${server}__$name"
        val tool = object : AgentTool {
            override val definition = AgentToolDefinition(modelName, "fixture", JsonObject(emptyMap()))
            override suspend fun execute(callId: String, arguments: JsonObject): AgentToolResult {
                executions.incrementAndGet()
                if (fail) throw IOException("connection lost after write")
                return AgentToolResult(callId, ToolResultContent.Text("""{"commit":{"sha":"abcdef1"}}"""), false)
            }
        }
        return ResolvedAgentTool(tool, server, server, name, modelName)
    }

    @Test
    fun atomicReservationBlocksParallelCopiesAndReorderedKeys() = runBlocking {
        val tool = guard.protect(fixture()).tool
        val reordered = Json.parseToJsonElement("""{"content":"private-source","repo":"b","path":"A.kt","owner":"a","message":"different"}""").jsonObject
        val results = List(12) { index ->
            async(Dispatchers.Default) { tool.execute("id-$index", if (index % 2 == 0) args else reordered) }
        }.awaitAll()
        assertEquals(1, executions.get())
        assertEquals(11, results.count { it.isError })
        assertTrue(results.filter { it.isError }.all { "private" !in it.content.toString() })
    }

    @Test
    fun unknownOutcomeIsNotRetriedAndNewRunIsIndependent() = runBlocking {
        val first = guard.protect(fixture("publish", fail = true)).tool
        assertTrue(runCatching { first.execute("first", args) }.exceptionOrNull() is IOException)
        assertTrue(guard.protect(fixture("publish")).tool.execute("retry", args).isError)
        assertFalse(McpReplayGuard("blocked", true).protect(fixture("publish")).tool.execute("first", args).isError)
        assertEquals(2, executions.get())
    }

    @Test
    fun readsCanRefreshButReusedIdsCannotMutateAnotherTarget() = runBlocking {
        val read = guard.protect(fixture("get_file_contents")).tool
        assertFalse(read.execute("a", args).isError)
        assertFalse(read.execute("b", args).isError)
        val write = guard.protect(fixture()).tool
        assertTrue(write.execute("a", args).isError)
        assertFalse(write.execute("c", args).isError)
        assertFalse(guard.protect(fixture(server = "two")).tool.execute("d", args).isError)
        assertFalse(write.execute("e", JsonObject(args - "content")).isError)
        assertEquals(5, executions.get())
    }

    @Test
    fun actualRunnerCannotRepeatWriteAfterSessionReset() = runBlocking {
        val platform = PlatformV2(uid = "p", name = "Test", compatibleType = ClientType.CUSTOM, apiUrl = "https://example.invalid", model = "test", maxTokens = 128)
        val request = ConversationTurn(MessageV2(content = "Publish A.kt once", platformType = null), null, true)
        val initial = PreparedContext(null, listOf(request), tokenBudget = TokenBudget(2048, 32, 128, 0, 0, remaining = 1888), coveredTurnCount = 0, sourcePrefixFingerprint = "")
        val tool = guard.protect(fixture())
        val text = TextContextCompactor { _, _, turns ->
            assertTrue(turns.none { "private-source" in it.userMessage.content })
            "Report progress."
        }
        val live = LiveCompaction(CompactionEngine(text, emptyList()), initial, listOf(tool)) { emptyList() }
        val resets = mutableListOf<PreparedContext>()
        val runner = AgentRunner { exchanges ->
            live.usage = ProviderEvent.Usage(1999, 30)
            live.afterExchange(exchanges, StringBuilder(), platform, {}) { resets += it }
        }
        var rounds = 0
        val session = object : AgentProviderSession {
            override fun streamRound(tools: List<AgentToolDefinition>, exchanges: List<AgentToolExchange>): Flow<ProviderEvent> {
                assertTrue(exchanges.isEmpty())
                if (++rounds == 3) return flowOf(ProviderEvent.Completed)
                return flowOf(ProviderEvent.ToolCall("id-$rounds", tool.modelToolName, args), ProviderEvent.Completed)
            }
        }
        val events = runner.run(session, listOf(tool.tool)).toList()
        assertEquals(1, executions.get())
        assertEquals(listOf(false, true), events.filterIsInstance<AgentRunEvent.ToolFinished>().map { it.result.isError })
        assertEquals(2, resets.size)
        val receipts = resets.last().turns.single { it.isToolHistory }.userMessage.content
        assertTrue("sha=abcdef1" in receipts && "duplicate blocked" in receipts)
        assertFalse("private-source" in receipts)
    }
}
