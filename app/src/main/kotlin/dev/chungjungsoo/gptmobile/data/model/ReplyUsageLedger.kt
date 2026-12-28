package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import java.math.BigDecimal

internal data class TokenRates(val input: BigDecimal, val cached: BigDecimal, val output: BigDecimal) {
    init {
        require(input.signum() >= 0 && cached.signum() >= 0 && output.signum() >= 0)
    }
}

internal data class ReplyUsage(
    val input: Long?,
    val cached: Long?,
    val output: Long?,
    val estimatedTokenCostUsd: BigDecimal?,
    val outputTokensPerSecond: Double?,
    val reasoning: Long?
)

// One ledger per assistant reply. Record terminal responses only, including tool rounds.
internal class ReplyUsageLedger {
    private val rounds = linkedMapOf<String, ResponseObject>()
    private var missingId = false

    fun record(response: ResponseObject) {
        if (response.id.isBlank()) {
            missingId = true
            return
        }
        if (rounds[response.id]?.usage == null) rounds[response.id] = response
    }

    fun summary(elapsedMillis: Long, rates: TokenRates? = null): ReplyUsage {
        val input = total { it.usage?.inputTokens }
        val output = total { it.usage?.outputTokens }
        val cached = total {
            val count = it.usage?.inputTokensDetails?.cachedTokens
            count?.takeIf { value -> value <= (it.usage?.inputTokens ?: -1) }
        }
        // Rates are USD per million tokens. Cached tokens are included in input.
        val cost = if (rates != null && input != null && output != null && cached != null) {
            val regular = rates.input * (input - cached).toBigDecimal()
            val discounted = rates.cached * cached.toBigDecimal()
            (regular + discounted + rates.output * output.toBigDecimal()).movePointLeft(6)
        } else {
            null
        }
        val speed = if (elapsedMillis > 0 && output != null) output * 1000.0 / elapsedMillis else null
        val reasoning = total { round ->
            round.usage?.outputTokensDetails?.reasoningTokens?.takeIf { it <= (round.usage?.outputTokens ?: -1) }
        }
        return ReplyUsage(input, cached, output, cost, speed, reasoning)
    }

    fun estimate(): ReplyEstimate? = if (missingId || rounds.isEmpty()) null else estimateReply(rounds.values)

    private fun total(count: (ResponseObject) -> Int?): Long? {
        if (missingId || rounds.isEmpty()) return null
        var result = 0L
        for (round in rounds.values) {
            val value = count(round) ?: return null
            if (value < 0) return null
            result += value
        }
        return result
    }
}
