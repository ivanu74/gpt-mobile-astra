package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.agent.AgentToolExchange
import dev.chungjungsoo.gptmobile.data.agent.AgentToolResult
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.ToolResultContent
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCompactionRecoveryTest {
    @Test
    fun secondNativeFailureRebuildsTheOriginalTaskOnceWithoutReplayingIt() = runBlocking {
        val platform = PlatformV2(uid = "test", name = "OpenAI", compatibleType = ClientType.OPENAI, apiUrl = "https://api.openai.com/v1/", model = "test", maxTokens = 128)
        val request = MessageV2(content = "CALL-ONCE: save the result then verify it", platformType = null)
        val initial = PreparedContext(
            instructions = null,
            turns = listOf(ConversationTurn(request, null, true)),
            tokenBudget = TokenBudget(2048, 20, 128, 0, 0, remaining = 1900),
            coveredTurnCount = 0,
            sourcePrefixFingerprint = "empty"
        )
        val window = """[{"type":"message","role":"user","content":"retained"},{"type":"compaction","encrypted_content":"opaque"}]"""
        val inputs = mutableListOf<CompactInput>()
        val native = object : ContextCompactor {
            override fun supports(platform: PlatformV2, estimatedTokens: Int) = true
            override suspend fun compact(input: CompactInput): CompactOutput {
                inputs += input
                if (inputs.size > 1) error("native unavailable")
                return CompactOutput(CompactionRepresentation.NATIVE_OPENAI, nativeItemsJson = window, coveredTurnCount = input.turns.size)
            }
        }
        val recovery = mutableListOf<String>()
        val text = TextContextCompactor { _, _, turns ->
            recovery += turns.dropLast(1).map { it.userMessage.content }
            "Saved and verified. Report the outcome."
        }
        val live = LiveCompaction(CompactionEngine(text, listOf(native)), initial) { emptyList() }
        val reopened = mutableListOf<PreparedContext>()
        for (operation in listOf("save", "verify")) {
            val call = ProviderEvent.ToolCall(operation, operation, JsonObject(emptyMap()))
            val result = AgentToolResult(operation, ToolResultContent.Text("receipt-$operation"), false)
            val exchange = AgentToolExchange(listOf(call), listOf(result))
            live.usage = ProviderEvent.Usage(1950, 80)
            val pending = live.afterExchange(listOf(exchange), StringBuilder(), platform, {}) { reopened += it }
            assertTrue(pending.isEmpty())
        }
        assertEquals(2, inputs.size)
        assertEquals(1, inputs.first().turns.count { request.content in it.userMessage.content })
        assertEquals(window, reopened.first().nativeItemsJson)
        assertEquals(window, inputs.last().existingNativeJson)
        assertFalse(inputs.last().turns.any { request.content in it.userMessage.content })
        assertEquals(1, recovery.count { request.content in it })
        assertEquals(1, recovery.count { "receipt-save" in it })
        assertEquals(1, recovery.count { "receipt-verify" in it })
        assertNull(reopened.last().nativeItemsJson)
        assertTrue(reopened.last().turns.any { "save completed" in it.userMessage.content && "verify completed" in it.userMessage.content })
        assertTrue(reopened.all { context -> context.turns.none { request.content in it.userMessage.content } })
    }
}
