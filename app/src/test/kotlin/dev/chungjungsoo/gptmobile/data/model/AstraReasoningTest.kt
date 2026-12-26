package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AstraReasoningTest {
    private val astra = PlatformV2(
        name = "Astra",
        compatibleType = ClientType.OPENAI,
        apiUrl = ModelConstants.OPENAI_API_URL,
        model = "gpt-6.3-astra",
        reasoning = true
    )

    @Test
    fun astraOffersOnlySupportedFixedLevels() {
        assertEquals(
            listOf("low", "medium", "high", "xhigh", "max"),
            offeredThinkingEfforts(astra).map { it.storageValue }
        )
    }

    @Test
    fun chatOverrideAndProfileKeepDistinctEfforts() {
        val profile = astra.copy(thinkingEffort = "max")
        val chat = applyChatThinkingEffort(profile, "xhigh")
        assertEquals("xhigh", openAiResponsesReasoning(chat)?.effort)
        assertEquals("max", openAiResponsesReasoning(profile)?.effort)
    }

    @Test
    fun disabledReasoningOmitsTheFieldEvenWithChatOverride() {
        val chat = applyChatThinkingEffort(astra.copy(reasoning = false), "xhigh")
        assertNull(openAiResponsesReasoning(chat))
    }
}
