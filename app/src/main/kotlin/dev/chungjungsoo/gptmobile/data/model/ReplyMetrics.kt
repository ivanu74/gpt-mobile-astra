package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import kotlinx.serialization.Serializable

@Serializable
data class ReplyMetrics(
    val input: Long?,
    val cached: Long?,
    val output: Long?,
    val reasoning: Long?,
    val firstTextMillis: Long?,
    val elapsedMillis: Long,
    val tokensPerSecond: Double?,
    val estimate: ReplyEstimate? = null
)

internal class ReplyMetricsTracker(private val official: Boolean = false, private val clock: () -> Long = System::nanoTime) {
    private val start = clock()
    private val ledger = ReplyUsageLedger()
    private var firstText: Long? = null

    private fun elapsed() = (clock() - start).coerceAtLeast(0L) / 1_000_000L

    fun onText(text: String) {
        if (firstText == null && text.isNotEmpty()) firstText = elapsed()
    }

    fun record(response: ResponseObject) = ledger.record(response)

    fun finish(): ReplyMetrics? {
        val duration = elapsed()
        val usage = ledger.summary(duration)
        if (usage.input == null && usage.output == null) return null
        return ReplyMetrics(
            input = usage.input,
            cached = usage.cached,
            output = usage.output,
            reasoning = usage.reasoning,
            firstTextMillis = firstText,
            elapsedMillis = duration,
            tokensPerSecond = usage.outputTokensPerSecond,
            estimate = if (official) ledger.estimate() else null
        )
    }
}
