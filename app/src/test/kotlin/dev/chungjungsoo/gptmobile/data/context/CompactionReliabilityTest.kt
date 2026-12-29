package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.agent.AgentToolExchange
import dev.chungjungsoo.gptmobile.data.agent.AgentToolResult
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.ToolResultContent
import dev.chungjungsoo.gptmobile.data.agent.provider.parseOpenAiNativeItems
import dev.chungjungsoo.gptmobile.data.database.entity.AssistantRevision
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.effectiveRunId
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import dev.chungjungsoo.gptmobile.data.repository.FakeModelCatalogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionReliabilityTest {
    private val platform = PlatformV2(uid = "test", name = "OpenAI", compatibleType = ClientType.OPENAI, apiUrl = "https://api.openai.com/v1/", model = "test", maxTokens = 128)
    private val store = InMemoryCompactionStore()
    private val users = listOf(user("earlier ".repeat(120)), user("current"))
    private val replies = listOf(listOf(MessageV2(content = "done", platformType = "test", currentRunId = "run")), emptyList())

    private fun user(text: String) = MessageV2(content = text, platformType = null)

    private fun coordinator(native: List<ContextCompactor> = emptyList(), generator: SummaryGenerator): CompactionCoordinator {
        val resolver = object : ModelCapacityResolver(store, FakeModelCatalogRepository(), "") {
            override suspend fun resolve(platform: PlatformV2) = ModelCapacityResolution.Known(
                ModelCapacity(platform.uid, platform.apiUrl, platform.model, detectedContextWindowTokens = 2048)
            )
        }
        return CompactionCoordinator(store, ContextBuilder(), resolver, TextContextCompactor.measured(generator), native)
    }

    @Test
    fun russianSummaryCanExceedEstimateTargetWhenItFits() = runBlocking {
        val summary = "Решение принято. ".repeat(20)
        assertTrue(TokenEstimator.estimateText(summary) > 128)
        val coordinator = coordinator { _, _, _ -> GeneratedSummary(summary, true, 110) }
        val result = coordinator.prepare(1, users, replies, platform, force = true) as CompactionOutcome.Compacted
        assertEquals(summary.trim(), result.prepared.summaryText)
        assertTrue(result.prepared.tokenBudget.remaining > 0)
        assertEquals(users.last(), result.prepared.turns.last().userMessage)
    }

    @Test
    fun oversizedOutputGetsOneSmallerRetryWithAStricterPrompt() = runBlocking {
        val caps = mutableListOf<Int>()
        val prompts = mutableListOf<String>()
        val coordinator = coordinator { profile, _, turns ->
            caps += checkNotNull(profile.maxTokens)
            prompts += turns.last().userMessage.content
            GeneratedSummary(if (caps.size == 1) "x".repeat(5000) else "done", true)
        }
        assertTrue(coordinator.prepare(1, users, replies, platform, force = true) is CompactionOutcome.Compacted)
        assertEquals(2, caps.size)
        assertTrue(caps.last() < caps.first())
        assertTrue(prompts.last().contains("terse"))
    }

    @Test
    fun incompleteEmptyAndOversizedSummariesNeverReplacePriorCheckpoint() = runBlocking {
        val initial = coordinator { _, _, _ -> GeneratedSummary("good", true) }
        val saved = initial.prepare(1, users, replies, platform, force = true) as CompactionOutcome.Compacted
        val nextUsers = users + user("new")
        val nextReplies = replies + listOf(emptyList<MessageV2>())
        val failures = listOf(GeneratedSummary("partial", false), GeneratedSummary(" ", true), GeneratedSummary("x".repeat(4096), true))
        for (failure in failures) {
            var calls = 0
            val coordinator = coordinator { _, _, _ ->
                calls++
                failure
            }
            val failed = coordinator.prepare(1, nextUsers, nextReplies, platform, force = true) as CompactionOutcome.Failed
            assertEquals(2, calls)
            assertEquals(saved.checkpoint, failed.preservedCheckpoint)
            assertEquals(saved.checkpoint, store.getCheckpoint(1, platform.uid))
        }
    }

    @Test
    fun tailIncludesCostOfRecentToolOutputAndUsesSelectedRevision() = runBlocking {
        val selected = replies.first().single().copy(
            revisions = listOf(AssistantRevision("older", createdAt = 1, runId = "old")),
            activeRevisionIndex = 0
        )
        val history = listOf(listOf(selected)) + replies
        val messages = listOf(user("start")) + users
        val attributed = ContextBuilder().build(messages, history, platform)
        assertEquals("old", attributed.first().assistantMessage?.effectiveRunId())
        val evidence = listOf(ToolEvidence("old", "read", "selected-result", false), ToolEvidence("run", "read", "large-result" + "x".repeat(8000), false))
        val batches = mutableListOf<String>()
        val coordinator = coordinator { _, _, turns ->
            batches += turns.joinToString { it.userMessage.content }
            GeneratedSummary("ok", true)
        }
        val result = coordinator.prepare(1, messages, history, platform, evidence) as CompactionOutcome.Compacted
        assertTrue(batches.any { "selected-result" in it })
        assertTrue(batches.any { "large-result" in it })
        assertEquals(2, result.checkpoint.coveredTurnCount)
        assertEquals(0, result.prepared.tokenBudget.toolEvidenceTokens)
        assertEquals("current", result.prepared.turns.last().userMessage.content)
    }

    @Test
    fun nativeFailureIsReportedOnceWithoutPayloadEvenWhenTextSucceeds() = runBlocking {
        var calls = 0
        val native = object : ContextCompactor {
            override fun supports(platform: PlatformV2, estimatedTokens: Int) = true
            override suspend fun compact(input: CompactInput): CompactOutput {
                calls++
                error("private message and credential")
            }
        }
        val lines = mutableListOf<String>()
        val coordinator = coordinator(listOf(native)) { _, _, _ -> GeneratedSummary("safe", true) }
        coordinator.engine.reporter = {
            lines += checkNotNull(it.line())
            error("storage unavailable")
        }
        val result = coordinator.prepare(1, users, replies, platform, force = true)
        assertTrue(result is CompactionOutcome.Compacted)
        assertEquals(1, calls)
        assertTrue("native=FAILED recovered=true" in lines.single())
        assertFalse("private" in lines.single())
    }

    @Test
    fun cancellationDoesNotRetryOrSave() = runBlocking {
        var calls = 0
        val coordinator = coordinator { _, _, _ ->
            calls++
            throw CancellationException()
        }
        val failure = runCatching { coordinator.prepare(1, users, replies, platform, force = true) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(1, calls)
        assertNull(store.getCheckpoint(1, platform.uid))
    }

    @Test
    fun retainedItemsRoundTripThroughTheActualRequestSerializer() {
        val raw = """[{"role":"assistant","type":"message","id":"m","content":[{"type":"output_text","text":"ok","annotations":[1]}]},{"type":"compaction","encrypted_content":"opaque"},{"type":"future","value":7}]"""
        val request = ResponsesRequest("test", parseOpenAiNativeItems(raw))
        val encoded = NetworkClient.openAIJson.encodeToJsonElement(ResponsesRequest.serializer(), request).jsonObject
        assertEquals(Json.parseToJsonElement(raw), encoded["input"])
        assertTrue(validWindow(CompactionRepresentation.NATIVE_OPENAI, raw))
        assertFalse(validWindow(CompactionRepresentation.NATIVE_OPENAI, "[{}]"))
    }

    @Test
    fun argumentsAndProviderOutputAreNotAddedTwice() = runBlocking {
        val coordinator = coordinator { _, _, _ -> error("unexpected compaction") }
        val initial = coordinator.prepare(1, listOf(user("current")), listOf(emptyList()), platform) as CompactionOutcome.Ready
        val live = LiveCompaction(coordinator.engine, initial.prepared) { error("unexpected rebuild") }
        val exchange = exchange("call", "a".repeat(4800), "ok")
        assertTrue(exchange.exchangeCost() in 1200L..1300L)
        live.usage = ProviderEvent.Usage(100, 1250)
        val retained = live.afterExchange(listOf(exchange), StringBuilder(), platform, {}) { error("unexpected reopen") }
        assertEquals(listOf(exchange), retained)
    }

    @Test
    fun repeatedMidRunCompactionCarriesTheTaskWithoutReissuingIt() = runBlocking {
        val batches = mutableListOf<String>()
        val coordinator = coordinator { _, _, turns ->
            batches += turns.joinToString { it.userMessage.content }
            GeneratedSummary("summary-${batches.size}", true)
        }
        val task = user("CALL-ONCE: save the report and explain the result")
        val initial = coordinator.prepare(1, listOf(users.first(), task), replies, platform) as CompactionOutcome.Ready
        val live = LiveCompaction(coordinator.engine, initial.prepared) { error("unexpected rebuild") }
        val progress = StringBuilder("first-progress")
        val reopened = mutableListOf<PreparedContext>()
        val first = exchange("one", "first-payload", "done")
        val second = exchange("two", "second-payload", "recent")
        val pending = live.afterExchange(listOf(first), progress, platform, {}) { error("premature compaction") }
        live.usage = ProviderEvent.Usage(1950, 80)
        val retained = live.afterExchange(pending + second, progress, platform, {}) { reopened += it }
        assertEquals(listOf(second), retained)
        assertTrue("first-payload" in batches.single())
        assertFalse("second-payload" in batches.single())
        assertTrue(task.content in batches.single())
        progress.append("later-progress")
        live.usage = ProviderEvent.Usage(1950, 80)
        val third = exchange("three", "third-payload", "recent")
        val last = live.afterExchange(retained + third, progress, platform, {}) { reopened += it }
        assertEquals(listOf(third), last)
        assertTrue("summary-1" in batches.last())
        assertTrue("second-payload" in batches.last())
        assertFalse("first-payload" in batches.last())
        assertFalse("first-progress" in batches.last())
        assertFalse("CALL-ONCE" in batches.last())
        assertEquals(2, reopened.size)
        reopened.forEach { context ->
            assertTrue(context.turns.none { "CALL-ONCE" in it.userMessage.content })
            assertTrue(context.turns.last().isCurrentTurn)
            assertTrue("Do not repeat" in context.turns.last().userMessage.content)
        }
        assertEquals(task, initial.prepared.turns.last().userMessage)
        assertTrue(reopened.last().turns.any { "one completed" in it.userMessage.content })
        assertNull(store.getCheckpoint(1, platform.uid))
    }

    @Test
    fun nativeFallbackRebuildsTaskAndBudgetsAttachmentsOnlyOnContinuation() = runBlocking {
        val image = ChatAttachment("/tmp/image", "", "image.png", "image/png", 20)
        val task = user("CALL-ONCE: publish the image").copy(id = 9, attachments = listOf(image))
        val original = ConversationTurn(task, null, true)
        val initial = PreparedContext(
            instructions = null,
            turns = listOf(original),
            nativeItemsJson = """[{"type":"compaction","encrypted_content":"opaque"}]""",
            representation = CompactionRepresentation.NATIVE_OPENAI,
            tokenBudget = TokenBudget(8192, 3200, 128, 0, 0, remaining = 4864),
            coveredTurnCount = 1,
            sourcePrefixFingerprint = "prior"
        )
        val source = mutableListOf<ConversationTurn>()
        val coordinator = coordinator { _, _, turns ->
            source += turns.dropLast(1)
            GeneratedSummary("Image published. Explain the result.", true)
        }
        val live = LiveCompaction(coordinator.engine, initial) { listOf(summaryTurn("Earlier history")) }
        live.usage = ProviderEvent.Usage(8100, 50)
        val reopened = mutableListOf<PreparedContext>()
        val retained = live.afterExchange(listOf(exchange("once", "payload", "done")), StringBuilder(), platform, {}) { reopened += it }
        assertTrue(retained.isEmpty())
        assertTrue(source.any { "Earlier history" in it.userMessage.content })
        assertEquals(1, source.count { task.content in it.userMessage.content })
        assertTrue(source.all { it.userMessage.attachments.isEmpty() })
        val next = reopened.single()
        assertNull(next.nativeItemsJson)
        assertTrue(next.turns.none { "CALL-ONCE" in it.userMessage.content })
        assertEquals(listOf(image), next.turns.flatMap { it.userMessage.attachments })
        assertEquals(0, next.turns.last().userMessage.id)
        assertEquals(TokenEstimator.estimateTurns(next.turns), next.tokenBudget.estimatedInputTokens)
        assertEquals(task, initial.turns.single().userMessage)
    }

    private fun exchange(id: String, payload: String, outcome: String) = AgentToolExchange(
        listOf(ProviderEvent.ToolCall(id, "write", JsonObject(mapOf("content" to JsonPrimitive(payload))))),
        listOf(AgentToolResult(id, ToolResultContent.Text(outcome), false))
    )
}
