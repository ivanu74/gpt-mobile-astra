package dev.chungjungsoo.gptmobile.data.repository

import android.content.Context
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.context.CompactionResult
import dev.chungjungsoo.gptmobile.data.context.CompactionStatus
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PersistAgentTurnRequest
import dev.chungjungsoo.gptmobile.data.database.entity.PersistAgentTurnResult
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.AstraFastModeStore
import dev.chungjungsoo.gptmobile.data.datastore.VerbosityStore
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseFunctionTool
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseTextConfig
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.model.AstraAudio
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import dev.chungjungsoo.gptmobile.data.model.supportsAstraFastMode
import dev.chungjungsoo.gptmobile.data.model.withAstraFastMode
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

// The same endpoint and API key can be used by multiple profiles. Scope the
// profile to the upstream chat flow, never to mutable state on the shared API.
internal class AstraChatProfile(val platform: PlatformV2, val verbosity: ReplyVerbosity? = null) : AbstractCoroutineContextElement(Key) {
    var recording: ChatAttachment? = null

    companion object Key : CoroutineContext.Key<AstraChatProfile>
}

internal class AstraChatRepository(
    private val delegate: ChatRepository,
    private val context: Context? = null,
    private val verbosity: VerbosityStore? = null
) : ChatRepository by delegate {
    private fun audioIssue(platform: PlatformV2, message: MessageV2): String? {
        val recordings = message.attachments.filter { it.isAudio }
        if (recordings.isEmpty()) return null
        val reason = when {
            !AstraAudio.supports(platform) -> R.string.astra_audio_profile
            recordings.size != 1 -> R.string.astra_audio_count
            !AstraAudio.valid(recordings.single()) -> R.string.astra_audio_invalid
            message.attachments.sumOf { it.sizeBytes } > AstraDocuments.MAX_BYTES -> R.string.astra_audio_size
            else -> return null
        }
        return context?.getString(reason) ?: "Check the recording and selected OpenAI model."
    }

    override suspend fun validateDraftCapacity(platform: PlatformV2, message: MessageV2): CompactionResult? {
        audioIssue(platform, message)?.let { return CompactionResult(CompactionStatus.FAILED, it) }
        return delegate.validateDraftCapacity(platform, message)
    }

    override suspend fun persistAgentTurn(request: PersistAgentTurnRequest): PersistAgentTurnResult {
        // Edit-and-resend bypasses draft validation. Reject a mixed model batch before any run starts.
        if (request.userMessage.attachments.any { it.isAudio }) {
            check(request.runs.all { it.providerSnapshot == ClientType.OPENAI.name && it.modelSnapshot == "gpt-6.3-astra" }) {
                context?.getString(R.string.astra_audio_profile) ?: "Audio requires GPT-6.3 Astra."
            }
        }
        val saved = delegate.persistAgentTurn(request)
        if (request.chatRoom.id == 0) {
            request.chatRoom.draftVerbosity?.value?.let { savePreference(saved.chatRoom.id, it) }
        }
        return saved
    }

    override suspend fun duplicateChatV2(chatRoom: ChatRoomV2): ChatRoomV2 {
        val duplicate = delegate.duplicateChatV2(chatRoom)
        verbosity?.chat(chatRoom.id)?.first()?.let { savePreference(duplicate.id, it) }
        return duplicate
    }

    override suspend fun deleteChatsV2(chatRooms: List<ChatRoomV2>) {
        delegate.deleteChatsV2(chatRooms)
        chatRooms.filter { it.id > 0 }.forEach { savePreference(it.id, null) }
    }

    private suspend fun savePreference(id: Int, value: ReplyVerbosity?) {
        try {
            verbosity?.saveChat(id, value)
        } catch (_: IOException) {
            // The Room operation already committed. Never report it as failed or repeat it.
        }
    }

    override suspend fun completeChat(
        userMessages: List<MessageV2>,
        assistantMessages: List<List<MessageV2>>,
        platform: PlatformV2,
        runId: String
    ): Flow<ApiState> {
        val last = userMessages.lastOrNull()
        val audio = last?.attachments?.any { it.isAudio } == true
        if (last != null) audioIssue(platform, last)?.let { return flowOf(ApiState.Error(it), ApiState.Done) }
        val level = if (ReplyVerbosity.supports(platform)) verbosity?.snapshot(platform.uid, last?.chatId ?: 0) else null
        val events = delegate.completeChat(userMessages, assistantMessages, platform, runId).flowOn(AstraChatProfile(platform, level))
        if (!audio) return events
        // Audio pricing and context units differ. Keep reported usage, but do not quote text-only rates.
        return flow {
            emitAll(events)
        }.map { if (it is ApiState.Metrics) ApiState.Metrics(it.value.copy(estimate = null)) else it }
    }
}

internal class AstraChatApi(
    private val delegate: OpenAIAPI,
    private val store: AstraFastModeStore,
    private val validationMessage: suspend (FunctionCallFailure) -> String = { it.message.orEmpty() }
) : OpenAIAPI by delegate {
    override fun streamResponses(
        request: ResponsesRequest,
        timeoutSeconds: Int,
        config: ProviderRequestConfig
    ): Flow<ResponsesStreamEvent> = flow {
        val run = currentCoroutineContext()[AstraChatProfile]
        val profile = run?.platform
        val outgoing = if (
            profile != null &&
            supportsAstraFastMode(profile) &&
            profile.apiUrl == config.apiUrl &&
            profile.token == config.token &&
            profile.model == request.model
        ) {
            val tiered = request.withAstraFastMode(profile, store.enabled(profile).first())
            val level = run.verbosity
            if (level != null && !config.isCompactionSummary && ReplyVerbosity.supports(profile)) {
                tiered.copy(text = ResponseTextConfig(level.wire))
            } else {
                tiered
            }
        } else {
            request.copy(serviceTier = null)
        }
        val events = delegate.streamResponses(outgoing, timeoutSeconds, config)
        val functions = outgoing.tools.orEmpty().filterIsInstance<ResponseFunctionTool>()
        if (functions.isNotEmpty() && dev.chungjungsoo.gptmobile.data.ModelConstants.isOfficialOpenAiApiUrl(config.apiUrl)) {
            // Validate on the transport dispatcher before buffering events for a UI collector.
            emitAll(events.validatedFunctionCalls(functions.map { it.name }.toSet(), validationMessage).flowOn(Dispatchers.IO))
        } else {
            emitAll(events)
        }
    }
}
