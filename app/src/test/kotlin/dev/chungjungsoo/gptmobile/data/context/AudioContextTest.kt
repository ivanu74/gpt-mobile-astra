package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.AgentToolExchange
import dev.chungjungsoo.gptmobile.data.agent.AgentToolResult
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.ToolResultContent
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.FakeModelCatalogRepository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioContextTest {
    private val profile = PlatformV2(uid = "openai", name = "OpenAI", compatibleType = ClientType.OPENAI, model = "gpt-6.3-astra", apiUrl = ModelConstants.OPENAI_API_URL, maxTokens = 128)
    private val audio = ChatAttachment("track", "track", "lesson.mp3", "audio/mpeg", 500_000, durationMs = 120_001)
    private val message = MessageV2(id = 10, content = "Explain", platformType = null, attachments = listOf(audio))
    private val source = mutableListOf<ConversationTurn>()
    private val store = InMemoryCompactionStore()
    private val resolver = object : ModelCapacityResolver(store, FakeModelCatalogRepository(), "") {
        override suspend fun resolve(platform: PlatformV2) = ModelCapacityResolution.Known(
            ModelCapacity(platform.uid, platform.apiUrl, platform.model, detectedContextWindowTokens = 8192)
        )
    }
    private val coordinator = CompactionCoordinator(
        store,
        ContextBuilder(),
        resolver,
        TextContextCompactor.measured { _, _, turns ->
            source += turns
            GeneratedSummary("Lesson discussed.", true)
        },
        emptyList()
    )

    @Test
    fun durationCountsInDraftAndCurrentTurnButNotNextPreview() = runBlocking {
        val plain = message.copy(attachments = emptyList())
        val full = draftTokens(message.content, message.attachments)
        assertEquals(1201, full - draftTokens(plain.content, emptyList()))
        assertEquals(full, TokenEstimator.estimateTurn(ConversationTurn(message, null, true)))
        val next = estimateContextBase(profile, 8192, listOf(message), emptyList(), emptyMap(), emptyMap(), null)
        assertEquals(draftTokens(plain.content, emptyList()), next.history)
    }

    @Test
    fun historyKeepsTextAnswerAndSiblingDocumentWithoutChangingTheSavedRow() {
        val pdf = ChatAttachment("doc", "doc", "lesson.pdf", "application/pdf", 100)
        val old = message.copy(attachments = listOf(audio, pdf))
        val answer = MessageV2(content = "Translation", platformType = profile.uid)
        val current = message.copy(id = 11)
        val turns = ContextBuilder().build(listOf(old, current), listOf(listOf(answer)), profile)
        assertEquals(old.copy(id = 0, attachments = listOf(pdf)), turns.first().userMessage)
        assertEquals(answer, turns.first().assistantMessage)
        assertEquals(current, turns.last().userMessage)
        assertEquals(listOf(audio, pdf), old.attachments)
    }

    @Test
    fun manualCompactionOmitsEvenTheLastRecordingAndRestoresOnFollowUp() = runBlocking {
        val saved = coordinator.prepare(1, listOf(message), emptyList(), profile, force = true, protectCurrent = false) as CompactionOutcome.Compacted
        assertTrue(source.any { message.content in it.userMessage.content })
        assertTrue(source.none { turn -> turn.userMessage.attachments.any { it.isAudio } })
        val followUp = MessageV2(content = "Vocabulary?", platformType = null)
        val next = coordinator.prepare(1, listOf(message, followUp), emptyList(), profile) as CompactionOutcome.Ready
        assertEquals(saved.prepared.summaryText, next.prepared.summaryText)
        assertEquals(1, next.prepared.coveredTurnCount)
        assertTrue(next.prepared.turns.all { it.userMessage.attachments.isEmpty() })
        assertEquals(listOf(audio), message.attachments)
    }

    @Test
    fun liveCompactionKeepsOneRecordingOnlyOnTheContinuation() = runBlocking {
        val initial = coordinator.prepare(1, listOf(message), emptyList(), profile) as CompactionOutcome.Ready
        val live = LiveCompaction(coordinator.engine, initial.prepared) { emptyList() }
        val exchange = AgentToolExchange(
            listOf(ProviderEvent.ToolCall("id", "lookup", JsonObject(emptyMap()))),
            listOf(AgentToolResult("id", ToolResultContent.Text("done"), false))
        )
        val reopened = mutableListOf<PreparedContext>()
        live.usage = ProviderEvent.Usage(8100, 50)
        live.afterExchange(listOf(exchange), StringBuilder(), profile, {}) { reopened += it }
        assertTrue(source.isNotEmpty() && source.all { it.userMessage.attachments.isEmpty() })
        val next = reopened.single()
        assertEquals(listOf(audio), next.turns.flatMap { it.userMessage.attachments })
        assertEquals(listOf(audio), next.turns.last().userMessage.attachments)
        assertEquals(TokenEstimator.estimateTurns(next.turns), next.tokenBudget.estimatedInputTokens)
    }
}
