package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.AstraFastModeStore
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseFunctionTool
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.model.supportsAstraFastMode
import dev.chungjungsoo.gptmobile.data.model.withAstraFastMode
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

// The same endpoint and API key can be used by multiple profiles. Scope the
// profile to the upstream chat flow, never to mutable state on the shared API.
internal class AstraChatProfile(val platform: PlatformV2) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AstraChatProfile>
}

internal class AstraChatRepository(private val delegate: ChatRepository) : ChatRepository by delegate {
    override suspend fun completeChat(
        userMessages: List<MessageV2>,
        assistantMessages: List<List<MessageV2>>,
        platform: PlatformV2,
        runId: String
    ): Flow<ApiState> = delegate.completeChat(userMessages, assistantMessages, platform, runId)
        .flowOn(AstraChatProfile(platform))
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
        val profile = currentCoroutineContext()[AstraChatProfile]?.platform
        val outgoing = if (
            profile != null &&
            supportsAstraFastMode(profile) &&
            profile.apiUrl == config.apiUrl &&
            profile.token == config.token &&
            profile.model == request.model
        ) {
            request.withAstraFastMode(profile, store.enabled(profile).first())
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
