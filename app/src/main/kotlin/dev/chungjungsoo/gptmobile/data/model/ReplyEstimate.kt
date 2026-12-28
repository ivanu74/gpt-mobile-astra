package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import java.math.BigDecimal
import kotlinx.serialization.Serializable

@Serializable
data class ReplyEstimate(val totalUsd: String, val searches: Int, val searchUsd: String, val tiers: List<String>)

// https://developers.openai.com/api/docs/pricing/ (2026-12-28). USD per million tokens.
private fun rates(input: String, cached: String, output: String) = TokenRates(input.toBigDecimal(), cached.toBigDecimal(), output.toBigDecimal())

private val snapshotSuffix = Regex("""-\d{4}-\d{2}-\d{2}$""")

private fun tokenRates(model: String, tier: String, input: Int): TokenRates? {
    val long = input > 272_000
    val fast = when (tier) {
        "default", "standard" -> false
        "priority", "fast" -> true
        else -> return null
    }
    val base = when (model.replace(snapshotSuffix, "")) {
        "gpt-6.3-astra", "gpt-6.2-astra" -> if (long) rates("16", "0.8", "60") else rates("8", "0.4", "40")
        "gpt-6.2-sol", "gpt-6.1-sol" -> if (long) rates("4", "0.2", "15") else rates("2", "0.1", "10")
        "gpt-6.1-terra" -> if (long) rates("2", "0.1", "7.5") else rates("1", "0.05", "5")
        "gpt-6-luna" -> if (long) rates("0.2", "0.02", "0.75") else rates("0.1", "0.01", "0.5")
        "gpt-5.6-sol" -> if (long) rates("10", "1", "45") else rates("5", "0.5", "30")
        "gpt-5.6-terra" -> if (long) rates("4", "0.4", "18") else rates("2", "0.2", "12")
        "gpt-5.6-luna" -> if (long) rates("0.4", "0.04", "1.8") else rates("0.2", "0.02", "1.2")
        "gpt-5.4" -> when {
            long && fast -> return null
            long -> rates("5", "0.5", "22.5")
            else -> rates("2.5", "0.25", "15")
        }
        "gpt-5.4-mini" -> rates("0.75", "0.075", "4.5")
        "gpt-5.4-nano" -> if (fast) return null else rates("0.2", "0.02", "1.25")
        else -> return null
    }
    if (!fast) return base
    val multiplier = 2.toBigDecimal()
    return TokenRates(base.input * multiplier, base.cached * multiplier, base.output * multiplier)
}

internal fun estimateReply(rounds: Collection<ResponseObject>): ReplyEstimate? {
    if (rounds.isEmpty()) return null
    val searches = mutableSetOf<String>()
    val tiers = linkedSetOf<String>()
    var tokens = BigDecimal.ZERO
    for (round in rounds) {
        val tier = round.serviceTier ?: return null
        val usage = round.usage ?: return null
        if ((usage.inputTokensDetails?.cacheWriteTokens ?: 0) != 0) return null
        val rates = tokenRates(round.model ?: return null, tier, usage.inputTokens ?: return null) ?: return null
        val single = ReplyUsageLedger().apply { record(round) }
        tokens += single.summary(0, rates).estimatedTokenCostUsd ?: return null
        tiers += tier
        for (item in round.output ?: return null) {
            when (item.type) {
                "web_search_call" -> {
                    if (item.status != "completed") return null
                    searches += item.id?.takeIf { it.isNotBlank() } ?: return null
                }
                "message", "reasoning", "function_call" -> Unit
                else -> return null
            }
        }
    }
    val fees = searches.size.toBigDecimal().movePointLeft(2)
    return ReplyEstimate((tokens + fees).stripTrailingZeros().toPlainString(), searches.size, fees.toPlainString(), tiers.toList())
}
