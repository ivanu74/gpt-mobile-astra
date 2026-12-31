package dev.chungjungsoo.gptmobile.data.agent.provider

import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseContentPart
import dev.chungjungsoo.gptmobile.data.model.AttachmentRemoteType
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment

internal fun ChatAttachment.documentPart(platformUid: String): ResponseContentPart {
    val ref = providerRefFor(platformUid)
    check(ref != null && ref.remoteType == AttachmentRemoteType.OPENAI_FILE && ref.remoteId.isNotBlank()) {
        "Document has no OpenAI file reference for this profile"
    }
    return ResponseContentPart(type = if (isAudio) "input_audio" else "input_file", fileId = ref.remoteId)
}
