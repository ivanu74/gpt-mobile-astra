package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ReasoningConfig
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AstraFastModeTest {
    private val platform = PlatformV2(
        name = "Astra",
        compatibleType = ClientType.OPENAI,
        apiUrl = ModelConstants.OPENAI_API_URL,
        model = "gpt-6.3-astra"
    )
    private val request = ResponsesRequest(model = platform.model, input = emptyList())

    @Test
    fun priorityCanBeTurnedOffWithoutChangingReasoning() {
        val original = request.copy(reasoning = ReasoningConfig(effort = "xhigh"))
        val fast = original.withAstraFastMode(platform, true)
        assertEquals(original.copy(serviceTier = "priority"), fast)
        assertEquals(original, fast.withAstraFastMode(platform, false))
    }

    @Test
    fun priorityDoesNotRequireReasoningOrTrailingSlash() {
        val profile = platform.copy(apiUrl = platform.apiUrl.trimEnd('/'))
        assertEquals(request.copy(serviceTier = "priority"), request.withAstraFastMode(profile, true))
    }

    @Test
    fun priorityIsNotForwardedToProxiesOtherProvidersOrOtherModels() {
        val fast = request.withAstraFastMode(platform, true)
        val proxy = platform.copy(apiUrl = "https://api.openai.com.example.org/v1/")
        val custom = platform.copy(compatibleType = ClientType.CUSTOM)
        val other = platform.copy(model = "gpt-5.4")
        assertNull(fast.withAstraFastMode(proxy, true).serviceTier)
        assertNull(fast.withAstraFastMode(custom, true).serviceTier)
        assertNull(fast.copy(model = other.model).withAstraFastMode(platform, true).serviceTier)
        assertNull(fast.copy(model = other.model).withAstraFastMode(other, true).serviceTier)
    }
}
