package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.network.CompactResponseFailure
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import java.net.SocketTimeoutException

internal enum class CompactProblem {
    NATIVE_FAILED,
    NATIVE_INVALID,
    SUMMARY_EMPTY,
    SUMMARY_INCOMPLETE,
    SUMMARY_OVER_BUDGET,
    SUMMARY_FAILED,
    CONTEXT_OVERFLOW,
    CHECKPOINT_FAILED
}

internal enum class NativeState { UNAVAILABLE, TOO_LARGE, FAILED, INVALID, NO_SPACE, SUCCESS, TIMEOUT, NETWORK, HTTP }

internal enum class CompactMode { AUTO, MANUAL, MID_RUN }

internal class SummaryFailure(
    val problem: CompactProblem,
    val estimate: Int = 0,
    val reported: Int? = null
) : IllegalStateException(problem.name)

internal class InvalidNativeWindow : IllegalStateException("Invalid compaction window")

// This is the entire allowlist for the shared device log. Never add exception text or provider data.
internal data class CompactDiagnostic(
    val mode: CompactMode,
    val limit: Int,
    var native: NativeState = NativeState.UNAVAILABLE,
    var attempt: Int = 0,
    var target: Int = 0,
    var estimated: Int = 0,
    var output: Int? = null,
    var problem: CompactProblem? = null,
    var httpStatus: Int? = null
) {
    fun nativeFailure(failure: Exception) {
        native = when (failure) {
            is CompactResponseFailure -> {
                httpStatus = failure.status.takeIf { it in 100..599 }
                if (failure.invalidBody) NativeState.INVALID else NativeState.HTTP
            }

            is InvalidNativeWindow -> NativeState.INVALID
            is HttpRequestTimeoutException, is SocketTimeoutException -> NativeState.TIMEOUT
            is IOException -> NativeState.NETWORK
            else -> NativeState.FAILED
        }
    }

    fun line(): String? {
        val code = problem ?: when (native) {
            NativeState.FAILED, NativeState.NETWORK, NativeState.TIMEOUT, NativeState.HTTP -> CompactProblem.NATIVE_FAILED
            NativeState.INVALID, NativeState.NO_SPACE -> CompactProblem.NATIVE_INVALID
            else -> return null
        }
        val status = httpStatus?.let { " http=$it" }.orEmpty()
        return "COMPACTION_$code mode=$mode native=$native recovered=${problem == null}$status attempt=$attempt target=$target estimated=$estimated output=${output ?: "unknown"} limit=$limit"
    }
}
