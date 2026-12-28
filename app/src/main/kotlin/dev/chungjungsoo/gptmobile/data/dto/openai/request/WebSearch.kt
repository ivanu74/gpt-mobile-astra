package dev.chungjungsoo.gptmobile.data.dto.openai.request

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType

internal fun supportsWebSearch(profile: PlatformV2): Boolean = profile.uid.isNotBlank() &&
    profile.compatibleType == ClientType.OPENAI && ModelConstants.isOfficialOpenAiApiUrl(profile.apiUrl) &&
    profile.model in ModelConstants.openaiModels

internal fun ResponsesRequest.withWebSearch(profile: PlatformV2, enabled: Boolean): ResponsesRequest {
    val allow = enabled && model == profile.model && supportsWebSearch(profile)
    if (!allow && tools.orEmpty().none { it is ResponseWebSearch }) return this
    val combined = tools.orEmpty().filterNot { it is ResponseWebSearch }.toMutableList()
    if (allow) combined.add(ResponseWebSearch)
    return copy(tools = combined.ifEmpty { null })
}
