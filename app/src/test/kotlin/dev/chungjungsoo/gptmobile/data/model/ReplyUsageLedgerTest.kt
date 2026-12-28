package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseInputTokensDetails
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyUsageLedgerTest {
    private val ledger = ReplyUsageLedger()
    private val rates = TokenRates("2".toBigDecimal(), "0.5".toBigDecimal(), "10".toBigDecimal())

    private fun round(id: String, input: Int, cached: Int?, output: Int) = ResponseObject(
        id = id,
        usage = ResponseUsage(input, output, inputTokensDetails = ResponseInputTokensDetails(cached))
    )

    @Test
    fun replayDoesNotDoubleBillAndCacheIsNotAdditionalInput() {
        val first = round("a", 100, 40, 10)
        ledger.record(first)
        ledger.record(round("b", 50, 0, 20))
        ledger.record(first)
        val usage = ledger.summary(2000, rates)
        assertEquals(150L, usage.input)
        assertEquals(40L, usage.cached)
        assertEquals(30L, usage.output)
        assertEquals(0, checkNotNull(usage.estimatedTokenCostUsd).compareTo("0.00054".toBigDecimal()))
        assertEquals(15.0, checkNotNull(usage.outputTokensPerSecond), 0.001)
    }

    @Test
    fun missingRoundIsNotZeroAndCanBeFilledOnReplay() {
        assertNull(ledger.summary(100).input)
        ledger.record(ResponseObject(id = "a"))
        ledger.record(round("b", 0, 0, 0))
        assertNull(ledger.summary(100, rates).estimatedTokenCostUsd)
        ledger.record(round("a", 0, 0, 0))
        assertEquals(0L, ledger.summary(0).input)
        assertNull(ledger.summary(0).outputTokensPerSecond)
        assertNull(ledger.summary(100).estimatedTokenCostUsd)
        assertEquals(0, checkNotNull(ledger.summary(100, rates).estimatedTokenCostUsd).signum())
    }

    @Test
    fun missingOrInconsistentCacheDoesNotProduceAnEstimate() {
        for (cached in listOf(null, -1, 11)) {
            val reply = ReplyUsageLedger()
            reply.record(round("a", 10, cached, 1))
            val usage = reply.summary(500, rates)
            assertNull(usage.cached)
            assertNull(usage.estimatedTokenCostUsd)
            assertEquals(1L, usage.output)
        }
    }
}
