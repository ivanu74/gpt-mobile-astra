package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseBillingItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseInputTokensDetails
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyEstimateTest {
    private val search = ResponseBillingItem("web_search_call", "ws_1", "completed")
    private val round = ResponseObject(
        id = "r1",
        model = "gpt-6.3-astra",
        serviceTier = "default",
        usage = ResponseUsage(100, 10, inputTokensDetails = ResponseInputTokensDetails(50)),
        output = listOf(search, search)
    )

    @Test
    fun mixedTiersAndReplayedSearchAreChargedOnce() {
        val tracker = ReplyMetricsTracker(official = true)
        tracker.record(round)
        tracker.record(round)
        tracker.record(round.copy(id = "r2", serviceTier = "priority", output = emptyList()))
        assertEquals(ReplyEstimate("0.01246", 1, "0.01", listOf("default", "priority")), tracker.finish()?.estimate)
    }

    @Test
    fun thresholdIncludesCachedTokensAndIsAppliedPerRound() {
        fun request(id: String, size: Int) = round.copy(
            id = id,
            output = emptyList(),
            usage = ResponseUsage(size, 0, inputTokensDetails = ResponseInputTokensDetails(size))
        )
        val rounds = listOf(request("short", 272000), request("long", 272001))
        assertEquals("0.3264008", estimateReply(rounds)?.totalUsd)
    }

    @Test
    fun incompleteOrUnofficialPricesAreNotZero() {
        val tracker = ReplyMetricsTracker(official = false)
        tracker.record(round)
        assertNull(tracker.finish()?.estimate)
        for (unknown in listOf(
            round.copy(model = "gpt-5.6"),
            round.copy(serviceTier = null),
            round.copy(output = null),
            round.copy(output = listOf(search.copy(status = "failed")))
        )) {
            assertNull(estimateReply(listOf(unknown)))
        }
    }
}
