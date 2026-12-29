package dev.chungjungsoo.gptmobile.data.context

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

internal enum class NativeState { UNAVAILABLE, TOO_LARGE, FAILED, INVALID, NO_SPACE, SUCCESS }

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
    var problem: CompactProblem? = null
) {
    fun line(): String? {
        val code = problem ?: when (native) {
            NativeState.FAILED -> CompactProblem.NATIVE_FAILED
            NativeState.INVALID, NativeState.NO_SPACE -> CompactProblem.NATIVE_INVALID
            else -> return null
        }
        return "COMPACTION_$code mode=$mode native=$native recovered=${problem == null} attempt=$attempt target=$target estimated=$estimated output=${output ?: "unknown"} limit=$limit"
    }
}
