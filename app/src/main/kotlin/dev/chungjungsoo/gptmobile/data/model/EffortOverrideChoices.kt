package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2

internal fun usesAstraEfforts(clientType: ClientType, model: String): Boolean =
    clientType == ClientType.OPENAI && model == "gpt-6.3-astra"

internal val legacyEfforts = ThinkingEffort.entries.filterNot { it == ThinkingEffort.XHIGH }
internal val astraEfforts = listOf(
    ThinkingEffort.LOW,
    ThinkingEffort.MEDIUM,
    ThinkingEffort.HIGH,
    ThinkingEffort.XHIGH,
    ThinkingEffort.MAX
)

// Manual configuration can narrow Astra's fixed set. Other providers retain
// their original ability to override the automatically detected choices.
internal fun effortOverrideChoices(platform: PlatformV2): List<ThinkingEffort> =
    if (usesAstraEfforts(platform.compatibleType, platform.model)) astraEfforts else legacyEfforts

internal fun effectiveEffortOverride(platform: PlatformV2): List<ThinkingEffort>? {
    val stored = parseSupportedEffortOverride(platform.supportedEffortLevels) ?: return null
    val choices = effortOverrideChoices(platform)
    return stored.filter { it in choices }.ifEmpty { null }
}
