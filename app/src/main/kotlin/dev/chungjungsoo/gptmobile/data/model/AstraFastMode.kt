package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest

fun supportsAstraFastMode(platform: PlatformV2): Boolean =
    platform.compatibleType == ClientType.OPENAI &&
        platform.model == "gpt-6.3-astra" &&
        ModelConstants.isOfficialOpenAiApiUrl(platform.apiUrl)

/** Check the outgoing model too: auxiliary requests may use a different model. */
internal fun ResponsesRequest.withAstraFastMode(platform: PlatformV2, enabled: Boolean): ResponsesRequest {
    val priority = enabled && model == platform.model && supportsAstraFastMode(platform)
    val tier = if (priority) "priority" else null
    return if (tier == serviceTier) this else copy(serviceTier = tier)
}
