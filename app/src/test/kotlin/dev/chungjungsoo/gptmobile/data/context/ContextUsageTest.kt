package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.AssistantRevision
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEvent
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEventStatus
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.FakeModelCatalogRepository
import dev.chungjungsoo.gptmobile.presentation.ui.chat.compactTokens
import dev.chungjungsoo.gptmobile.presentation.ui.chat.mostConstrained
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextUsageTest {
    private val profile = PlatformV2(
        uid = "p",
        name = "Test",
        compatibleType = ClientType.CUSTOM,
        apiUrl = "https://example.invalid",
        model = "test",
        systemPrompt = "Instructions",
        maxTokens = 512
    )
    private val users = listOf(MessageV2(content = "original question".repeat(100), platformType = null))
    private val reply = MessageV2(
        content = "unused".repeat(400),
        platformType = "p",
        currentRunId = "new",
        revisions = listOf(AssistantRevision("selected reply", createdAt = 1, runId = "selected")),
        activeRevisionIndex = 0
    )
    private val answers = listOf(listOf(reply, reply.copy(platformType = "other", activeRevisionIndex = -1)))
    private val definitions = mapOf("current_date" to 54, "mcp__test__read" to 200)
    private val capacity = ModelCapacity(profile.uid, profile.apiUrl, profile.model, 8192)

    @Test
    fun previewMatchesPreparedBudgetForSelectedAnswerAndBoundedToolHistory() = runBlocking {
        val event = ToolEvent(
            eventId = "event",
            runId = "selected",
            sequence = 0,
            callId = "call",
            connectionUidSnapshot = "connection",
            connectionNameSnapshot = null,
            toolName = "read",
            modelToolName = "mcp__test__read",
            arguments = "{}",
            result = "irrelevant payload".repeat(10000),
            resultType = null,
            status = ToolEventStatus.COMPLETED
        )
        val events = mapOf("selected" to listOf(event), "new" to listOf(event.copy(runId = "new")))
        val base = estimateContextBase(profile, 8192, users, answers, events, definitions, null)
        assertTrue(base.ledger in 1..4096)
        val draft = "Далее 👋"
        val usage = base.withDraft(draftTokens(draft, emptyList()), false)
        val store = InMemoryCompactionStore()
        val resolver = object : ModelCapacityResolver(store, FakeModelCatalogRepository(), "") {
            override suspend fun resolve(platform: PlatformV2) = ModelCapacityResolution.Known(capacity)
        }
        val coordinator = CompactionCoordinator(store, ContextBuilder(), resolver, TextContextCompactor { _, _, _ -> error("Unexpected compaction") }, emptyList())
        val prepared = coordinator.prepare(
            1,
            users + MessageV2(content = draft, platformType = null),
            answers,
            profile,
            toolDefinitionNames = definitions.keys.toList(),
            toolDefinitionTokens = definitions.values.sum(),
            history = ToolHistory().also { it.add(event) }
        ) as CompactionOutcome.Ready
        val budget = prepared.prepared.tokenBudget
        assertEquals(budget.estimatedInputTokens, usage.input)
        assertEquals(budget.outputReserve, usage.reserve)
        assertEquals(budget.remaining, usage.remaining)
        assertTrue(base.withDraft(0, true).input > base.withDraft(0, false).input)
    }

    @Test
    fun checkpointsReplaceOnlyTheirCoveredPrefixAndInvalidOnesFallBackToHistory() = runBlocking {
        val turns = ContextBuilder().build(users, answers, profile)
        val summary = SerializedWorkingContext(CompactionRepresentation.TEXT_SUMMARY, summaryText = "brief")
        val checkpoint = ContextCheckpoint(
            chatId = 1,
            platformUid = profile.uid,
            sourcePrefixFingerprint = CompactionKeys.sourceFingerprint(turns, profile, toolDefinitionNames = definitions.keys.toList()),
            endpointModelKey = CompactionKeys.endpointModelKey(profile),
            coveredTurnCount = 1,
            representation = summary.representation,
            serializedWorkingContext = Json.encodeToString(summary),
            updatedAt = 1
        )
        val tail = MessageV2(content = "recent", platformType = null)
        suspend fun cost(saved: ContextCheckpoint?) = estimateContextBase(profile, 8192, users + tail, answers, emptyMap(), definitions, saved).history
        val recent = TokenEstimator.estimateTurn(ConversationTurn(tail, null, false))
        assertEquals(recent + TokenEstimator.estimateTurn(summaryTurn("brief")), cost(checkpoint))
        val native = SerializedWorkingContext(CompactionRepresentation.NATIVE_OPENAI, nativeItemsJson = """[{"type":"compaction","encrypted_content":"opaque"}]""")
        assertEquals(recent + TokenEstimator.estimateText(native.nativeItemsJson), cost(checkpoint.copy(representation = native.representation, serializedWorkingContext = Json.encodeToString(native))))
        val raw = cost(null)
        assertTrue(raw > cost(checkpoint))
        assertEquals(raw, cost(checkpoint.copy(sourcePrefixFingerprint = "stale")))
        assertEquals(raw, cost(checkpoint.copy(endpointModelKey = "other")))
        assertEquals(raw, cost(checkpoint.copy(serializedWorkingContext = "invalid")))
    }

    @Test
    fun documentsUseSizeAndTypeWithoutOpeningFilesOrChangingSendValidation() {
        fun file(name: String, bytes: Long) = ChatAttachment("missing", "missing", name, "text/plain", bytes)
        val source = file("code.kt", 12000)
        val text = file("file.txt", 12000)
        val image = file("image.png", 12000).copy(mimeType = "image/png", width = 32, height = 32)
        fun cost(file: ChatAttachment) = draftTokens("", listOf(file))
        assertEquals(0, draftTokens("", emptyList()))
        assertTrue(cost(source) > cost(text))
        assertTrue(cost(text) > cost(text.copy(sizeBytes = 100)))
        assertTrue(cost(file("notes.pdf", 80000)) > cost(file("notes.pdf", 8000)))
        assertTrue(cost(image) < cost(image.copy(width = 512)))
        val draft = MessageV2(content = "", platformType = null, attachments = listOf(source))
        assertTrue(cost(source) > TokenEstimator.estimateTurn(ConversationTurn(draft, null, true)))
    }

    @Test
    fun reserveIsNotInputAndWarningsDistinguishHistoryFromProtectedDraft() {
        val base = ContextBase("p", 1000, 200, 100, 500, 0)
        val almost = base.withDraft(199, false)
        assertEquals(799, almost.input)
        assertEquals(1, almost.remaining)
        assertFalse(almost.needsCompaction)
        assertTrue(base.withDraft(200, false).needsCompaction)
        val large = base.withDraft(Int.MAX_VALUE, false)
        assertTrue(large.tooLarge)
        assertFalse(large.needsCompaction)
        assertEquals(0, large.remaining)
        assertEquals(1f, large.fraction, 0f)
        assertEquals(large, listOf(almost, large).mostConstrained())
    }

    @Test
    fun unknownWindowIsNotZeroAndSavedOverrideWins() {
        assertNull(storedWindow(profile, null))
        assertEquals(8192, storedWindow(profile, capacity))
        assertEquals(512000, storedWindow(profile, capacity.copy(overrideContextWindowTokens = 512000)))
        val unknown = ContextUsage("x", 8000, 1024, null, 500)
        assertNull(unknown.remaining)
        assertFalse(unknown.needsCompaction)
        val known = ContextUsage("y", 48000, 4096, 256000, 100)
        assertEquals(known, listOf(unknown, known).mostConstrained())
        assertEquals("48K", compactTokens(known.input))
        assertEquals("256K", compactTokens(256000))
        assertEquals("999", compactTokens(999))
        assertEquals("1.5K", compactTokens(1500))
        assertEquals("1M", compactTokens(1000000))
    }
}
