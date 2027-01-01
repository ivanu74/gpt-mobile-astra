package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.context.CompactProblem
import dev.chungjungsoo.gptmobile.data.context.GeneratedSummary
import dev.chungjungsoo.gptmobile.data.context.SummaryFailure
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

// The normal adapter may synthesize Completed on EOF. Only a provider terminal event can
// authorize replacing a checkpoint on the official Responses endpoint.
internal class SummaryResponsesApi(private val delegate: OpenAIAPI) : OpenAIAPI by delegate {
    override fun streamResponses(request: ResponsesRequest, timeoutSeconds: Int, config: ProviderRequestConfig): Flow<ResponsesStreamEvent> = flow {
        check(request.tools.isNullOrEmpty() && request.previousResponseId == null && !config.resumableReplies)
        var complete = false
        delegate.streamResponses(request, timeoutSeconds, config.copy(isCompactionSummary = true)).collect { event ->
            if (event is ResponseCompletedEvent) {
                complete = event.response.error == null && (event.response.status == null || event.response.status == "completed")
            }
            emit(event)
        }
        if (!complete) throw SummaryFailure(CompactProblem.SUMMARY_INCOMPLETE)
    }
}

internal suspend fun Flow<ProviderEvent>.collectSummary(): GeneratedSummary {
    val text = StringBuilder()
    var completed = false
    var output: Int? = null
    collect { event ->
        when (event) {
            is ProviderEvent.TextDelta -> text.append(event.text)
            is ProviderEvent.Usage -> output = event.outputTokens
            ProviderEvent.Completed -> completed = true
            is ProviderEvent.Failed, is ProviderEvent.ToolCall, is ProviderEvent.ToolResult -> throw SummaryFailure(CompactProblem.SUMMARY_FAILED)
            else -> Unit
        }
    }
    return GeneratedSummary(text.toString(), completed, output)
}
