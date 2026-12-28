package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.database.entity.AssistantTimelineListConverter
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import dev.chungjungsoo.gptmobile.util.collectApiStateUpdates
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyMetricsTest {
    @Test
    fun reasoningIsIncludedInOutputAndReplayDoesNotResetTiming() {
        var time = 100L
        val tracker = ReplyMetricsTracker { time }
        tracker.onText("")
        time += 250_000_000L
        tracker.onText("Hello")
        val data = """{"type":"response.completed","response":{"id":"r","usage":{"input_tokens":12,"input_tokens_details":{"cached_tokens":2},"output_tokens":10,"output_tokens_details":{"reasoning_tokens":4}}}}"""
        val event = NetworkClient.openAIJson.decodeFromString(ResponsesStreamEvent.serializer(), data) as ResponseCompletedEvent
        tracker.record(event.response)
        time += 1_750_000_000L
        tracker.onText("!")
        tracker.record(event.response)
        assertEquals(ReplyMetrics(12, 2, 10, 4, 250, 2000, 5.0), tracker.finish())
    }

    @Test
    fun unreportedUsageDoesNotCreateStatistics() {
        assertNull(ReplyMetricsTracker().finish())
    }

    @Test
    fun timelinePreservesStatisticsWithoutChangingAnswerText() = runTest {
        val converter = AssistantTimelineListConverter()
        val metrics = ReplyMetrics(10, null, 2, null, 150, 500, 4.0)
        var saved = ""
        flowOf<ApiState>(ApiState.Success("answer"), ApiState.Metrics(metrics), ApiState.Done)
            .collectApiStateUpdates(onUpdate = { _, _, items -> saved = converter.fromList(items) })
        val item = converter.fromString(saved).single()
        assertEquals("answer", item.content)
        assertEquals(metrics, item.metrics)
        assertNull(converter.fromString("""[{"type":"TEXT","content":"old"}]""").single().metrics)
    }
}
