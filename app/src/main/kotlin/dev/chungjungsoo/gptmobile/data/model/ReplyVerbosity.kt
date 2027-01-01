package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2

enum class ReplyVerbosity(val wire: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    companion object {
        fun parse(value: String?): ReplyVerbosity? = entries.firstOrNull { it.wire == value }

        fun supports(profile: PlatformV2): Boolean = profile.compatibleType == ClientType.OPENAI &&
            profile.model == "gpt-6.3-astra" &&
            ModelConstants.isOfficialOpenAiApiUrl(profile.apiUrl) &&
            profile.uid.isNotBlank()
    }
}
