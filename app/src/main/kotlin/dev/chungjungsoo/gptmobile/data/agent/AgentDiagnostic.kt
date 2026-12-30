package dev.chungjungsoo.gptmobile.data.agent

import io.ktor.client.plugins.HttpRequestTimeoutException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext

internal enum class AgentStop { AGENT_RUN_TIMEOUT, AGENT_ROUND_LIMIT, AGENT_TOOL_LIMIT }
internal enum class ResumeStop { INVALID_ID, MISSING_SEQUENCE, ATTEMPTS_EXHAUSTED, NON_RETRYABLE }
internal enum class StreamCause { EOF, SOCKET_TIMEOUT, REQUEST_TIMEOUT, TLS, PROTOCOL, NETWORK }

internal fun streamCause(error: Throwable): StreamCause {
    for (cause in generateSequence(error) { it.cause }.take(8)) {
        when (cause) {
            is HttpRequestTimeoutException -> return StreamCause.REQUEST_TIMEOUT
            is SocketTimeoutException -> return StreamCause.SOCKET_TIMEOUT
            is SSLException -> return StreamCause.TLS
            is ProtocolException -> return StreamCause.PROTOCOL
        }
    }
    return StreamCause.NETWORK
}

// One instance per reply. Transport failures are candidates only: the repository may
// retry without tools or reasoning, and compaction has its own diagnostic path.
internal class AgentDiagnostic : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AgentDiagnostic>

    @Volatile
    private var candidate: String? = null

    @Volatile
    var line: String? = null
        private set

    fun beginRound() {
        line = null
        candidate = null
    }

    fun http(status: Int) {
        if (status in 400..599) candidate = "GENERATION_HTTP status=$status"
    }

    fun timeout(error: Throwable) {
        if (error is CancellationException) return
        val cause = streamCause(error)
        if (cause == StreamCause.REQUEST_TIMEOUT || cause == StreamCause.SOCKET_TIMEOUT) {
            candidate = "GENERATION_TIMEOUT cause=$cause"
        }
    }

    fun resume(reason: ResumeStop, cause: StreamCause, attempts: Int, partial: Boolean) {
        candidate = "OPENAI_RESUME_UNAVAILABLE reason=$reason cause=$cause attempts=$attempts partial=$partial"
    }

    fun providerFailed() {
        line = candidate
    }

    fun stop(reason: AgentStop, limit: Long) {
        val unit = if (reason == AgentStop.AGENT_RUN_TIMEOUT) "limitMs" else "limit"
        line = "$reason $unit=$limit"
    }
}

internal suspend fun generationHttpFailure(status: Int) {
    currentCoroutineContext()[AgentDiagnostic]?.http(status)
}

internal suspend fun generationTimeout(error: Throwable) {
    currentCoroutineContext()[AgentDiagnostic]?.timeout(error)
}
