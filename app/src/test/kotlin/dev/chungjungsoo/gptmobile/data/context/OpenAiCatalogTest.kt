package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAiCatalogTest {
    private val profile = PlatformV2(
        uid = "openai",
        name = "OpenAI",
        compatibleType = ClientType.OPENAI,
        apiUrl = "https://api.openai.com/v1",
        model = "gpt-6.3-astra",
        maxTokens = 150_000
    )

    @Test
    fun `Astra leads the catalog and all four presets cap explicit output`() {
        val presets = listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna")
        assertEquals(presets.first(), ModelConstants.defaultModel(ClientType.OPENAI))
        assertEquals(presets, ModelConstants.openaiModels.take(4))
        presets.forEach { model ->
            assertEquals(128_000, resolvedOutputTokenCap(profile.copy(model = model)))
        }
    }

    @Test
    fun `smaller and unset limits are preserved`() {
        assertNull(resolvedOutputTokenCap(profile.copy(maxTokens = null)))
        assertNull(resolvedOutputTokenCap(profile.copy(maxTokens = 0)))
        assertEquals(8192, resolvedOutputTokenCap(profile.copy(maxTokens = 8192)))
    }

    @Test
    fun `limit excludes other endpoints clients and unlisted models`() {
        assertEquals(150_000, resolvedOutputTokenCap(profile.copy(apiUrl = "https://proxy.example/v1/")))
        assertEquals(150_000, resolvedOutputTokenCap(profile.copy(compatibleType = ClientType.CUSTOM)))
        assertEquals(150_000, resolvedOutputTokenCap(profile.copy(model = "gpt-5.6")))
        assertEquals(150_000, resolvedOutputTokenCap(profile.copy(model = "gpt-6.3-astra-custom")))
    }
}
