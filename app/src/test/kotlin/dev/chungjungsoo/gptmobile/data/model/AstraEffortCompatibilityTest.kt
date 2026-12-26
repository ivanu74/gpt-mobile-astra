package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AstraEffortCompatibilityTest {
    private val profile = PlatformV2(
        name = "Astra",
        compatibleType = ClientType.OPENAI,
        apiUrl = ModelConstants.OPENAI_API_URL,
        model = "gpt-6.3-astra",
        reasoning = true,
        thinkingEffort = "max"
    )

    @Test
    fun chatPickerAndBothRequestFormatsAgree() {
        for (level in listOf("low", "medium", "high", "xhigh", "max")) {
            val state = thinkingEffortControlState(listOf(profile), level)
            assertEquals(level, state.selectedEffort?.storageValue)
            assertFalse(state.adjustedToNearest)
            val request = applyChatThinkingEffort(profile, level)
            assertEquals(level, openAiResponsesReasoning(request)?.effort)
            assertEquals(level, openAIChatReasoningFields(request).reasoningEffort)
        }
        assertEquals("max", thinkingEffortControlState(listOf(profile), null).selectedEffort?.storageValue)
    }

    @Test
    fun legacyMinimalIsClampedWithoutChangingStorage() {
        val legacy = profile.copy(thinkingEffort = "minimal", supportedEffortLevels = "minimal,low,high")
        assertEquals(listOf("low", "high"), offeredThinkingEfforts(legacy).map { it.storageValue })
        assertEquals("low", openAiResponsesReasoning(legacy)?.effort)
        assertEquals("minimal", legacy.thinkingEffort)
    }

    @Test
    fun chatOverrideDoesNotUndoRetrySuppression() {
        val retry = profile.copy().also { it.omitThinkingEffort = true }
        assertNull(openAiResponsesReasoning(applyChatThinkingEffort(retry, "xhigh")))
    }

    @Test
    fun extraLevelDoesNotChangeOtherModelsOrLegacyTies() {
        for ((client, model) in listOf(
            ClientType.ANTHROPIC to "claude-sonnet-4-5",
            ClientType.GOOGLE to "gemini-2.5-flash",
            ClientType.OPENAI to "gpt-6"
        )) {
            val levels = automaticOfferedThinkingEfforts(client, model)
            assertEquals(listOf("minimal", "low", "medium", "high", "max"), levels.map { it.storageValue })
        }
        val sparse = listOf(ThinkingEffort.MINIMAL, ThinkingEffort.MAX)
        assertEquals(ThinkingEffort.MAX, nearestThinkingEffort(ThinkingEffort.MEDIUM, sparse))
    }
}
