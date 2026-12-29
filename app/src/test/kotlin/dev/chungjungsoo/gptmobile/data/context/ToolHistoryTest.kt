package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.AssistantRevision
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEvent
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEventStatus
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.FakeModelCatalogRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolHistoryTest {
    private val sha = "a".repeat(40)
    private val file = """{"owner":"example","repo":"demo","ref":"work","path":"src/Файл.kt"}"""
    private val source = "private-source-😀".repeat(1600)
    private val update = """{"owner":"example","repo":"demo","branch":"work","path":"src/Файл.kt","content":"$source"}"""
    private val receipt = """{"content":{"sha":"bbbbbbb"},"commit":{"sha":"$sha","message":"private-message"}}"""

    private fun event(name: String, args: String, result: String?, index: Int = 0) = ToolEvent(
        eventId = "event-$index",
        runId = "selected",
        sequence = index,
        callId = "call-$index",
        connectionUidSnapshot = "connection-a",
        connectionNameSnapshot = "private-server",
        toolName = name,
        modelToolName = "mcp__test__$name",
        arguments = args,
        result = result,
        resultType = null,
        status = ToolEventStatus.COMPLETED
    )

    private fun render(events: List<ToolEvent>, limit: Int = 4096): ConversationTurn {
        val history = ToolHistory()
        events.forEach(history::add)
        return checkNotNull(history.render(limit))
    }

    @Test
    fun largeRepeatedReadsAndWritesShrinkByAtLeastNinetyPercentWithoutChangingTraces() {
        val result = """{"text":["successfully downloaded text file (SHA: $sha)","$source"]}"""
        val reads = List(64) { event("get_file_contents", file, result, it) }
        val events = reads + event("create_or_update_file", update, receipt, 64) + event("create_or_update_file", update, receipt, 65)
        val before = events.sumOf { TokenEstimator.estimateText(it.arguments) + TokenEstimator.estimateText(it.result) }
        val after = render(events)
        val text = after.userMessage.content
        assertTrue(TokenEstimator.estimateTurn(after) * 10 < before)
        assertFalse("private" in text)
        assertEquals(1, text.lines().count { "get_file_contents" in it })
        assertEquals(2, text.lines().count { "create_or_update_file" in it && "src/Файл.kt" in it && sha in it && "work" in it })
        assertEquals(result, events.first().result)
        assertEquals(update, events.last().arguments)
    }

    @Test
    fun fileVersionsAndConnectionsAreIndependent() {
        val a = event("get_file_contents", file, """{"sha":"$sha"}""")
        val b = a.copy(result = """{"sha":"ccccccc"}""")
        val c = a.copy(connectionUidSnapshot = "connection-b")
        val text = render(listOf(a, b, c, a)).userMessage.content
        assertEquals(3, text.lines().count { "get_file_contents" in it })
        assertTrue("ccccccc" in text)
    }

    @Test
    fun latestCheckPerCommitWinsWithoutLogs() {
        fun ci(revision: String, state: String) = event(
            "pull_request_read",
            """{"method":"get_check_runs","pullNumber":18}""",
            """{"check_runs":[{"name":"Validate","head_sha":"$revision","conclusion":"$state","output":"private-log"}]}"""
        )
        val text = render(listOf(ci(sha, "queued"), ci("bbbbbbb", "failure"), ci(sha, "success"))).userMessage.content
        assertFalse("queued" in text || "private" in text)
        assertTrue("sha=$sha Validate=success" in text)
        assertTrue("sha=bbbbbbb Validate=failure" in text)
    }

    @Test
    fun multiFileCommitAndPullRequestKeepIdentifiersOnly() {
        val files = """{"files":[{"path":"A.kt","content":"$source"},{"path":"B.kt","content":"private"}]}"""
        val commit = event("push_files", files, """{"object":{"sha":"$sha"}}""")
        val pr = event("create_pull_request", """{"head":"work","base":"main","body":"private"}""", """{"url":"https://github.com/example/demo/pull/19"}""", 1)
        val text = render(listOf(commit, pr)).userMessage.content
        assertTrue("files=2 A.kt B.kt" in text && sha in text)
        assertTrue("head=work base=main PR=19" in text)
        assertFalse("private" in text)
    }

    @Test
    fun missingAndInterruptedResultsNeverClaimCompletionOrLeakFragments() {
        val bad = event("unknown", "{\"content\":\"private", null)
        val cases = listOf(ToolEventStatus.PENDING, ToolEventStatus.RUNNING, ToolEventStatus.CANCELED, ToolEventStatus.FAILED, "other")
        val text = render(cases.map { bad.copy(status = it, result = "private") } + bad).userMessage.content
        assertFalse("[completed]" in text || "private" in text)
        assertTrue("cancelled; unconfirmed" in text && "failed; remote state unconfirmed" in text)
        assertEquals(6, text.lines().count { "arguments unavailable" in it })
    }

    @Test
    fun manyOperationsKeepWarningAndPreferUncertainReceipts() {
        val uncertain = event("create_or_update_file", update, null).copy(status = ToolEventStatus.CANCELED)
        val events = listOf(uncertain) + List(500) { event("push_files", "{}", receipt, it + 1) }
        for (limit in listOf(200, 4096, 8000)) {
            val turn = render(events, limit)
            assertTrue(TokenEstimator.estimateTurn(turn) <= minOf(limit, 4096))
            assertTrue("cancelled; unconfirmed" in turn.userMessage.content)
            assertTrue("Omitted:" in turn.userMessage.content)
        }
        assertTrue(runCatching { render(events, 10) }.exceptionOrNull() is SummaryFailure)
    }

    @Test
    fun queriesOnlySelectedRevisionAndProfileAndRestoresSequenceOrder() = runBlocking {
        val reply = MessageV2(
            content = "new",
            platformType = "profile",
            currentRunId = "latest",
            activeRevisionIndex = 0,
            revisions = listOf(AssistantRevision("older", createdAt = 1, runId = "selected"))
        )
        val messages = listOf(listOf(reply, reply.copy(platformType = "other", activeRevisionIndex = -1)))
        val history = loadToolHistory(messages, "profile") { ids ->
            assertEquals(listOf("selected"), ids)
            listOf(event("push_files", "{}", receipt, 2), event("push_files", "{}", receipt, 1))
        }
        val text = checkNotNull(history.render(1024)).userMessage.content
        assertTrue(text.indexOf("call-1") in 0 until text.indexOf("call-2"))
        assertNull(loadToolHistory(messages, "missing") { error("no query expected") }.render(1024))
    }

    @Test
    fun receiptsSurviveAutomaticManualAndRestoredContextsOutsideGeneratedSummary() = runBlocking {
        val store = InMemoryCompactionStore()
        val platform = PlatformV2(uid = "p", name = "Test", compatibleType = ClientType.CUSTOM, apiUrl = "https://example.invalid", model = "test", maxTokens = 128)
        val resolver = object : ModelCapacityResolver(store, FakeModelCatalogRepository(), "") {
            override suspend fun resolve(platform: PlatformV2) = ModelCapacityResolution.Known(ModelCapacity("p", platform.apiUrl, platform.model, detectedContextWindowTokens = 2048))
        }
        val text = TextContextCompactor { _, _, turns ->
            assertTrue(turns.none { it.isToolHistory || "private" in it.userMessage.content })
            "Earlier work summarized."
        }
        val coordinator = CompactionCoordinator(store, ContextBuilder(), resolver, text, emptyList())
        val history = ToolHistory().also { it.add(event("create_or_update_file", update, receipt)) }
        val current = MessageV2(content = "Сохрани мой код: fun example() = 123", platformType = null)
        val answers = listOf(listOf(MessageV2(content = "ok", platformType = "p", currentRunId = "selected")), emptyList())
        for (manual in listOf(true, false)) {
            val id = if (manual) 1 else 2
            val users = listOf(current.copy(content = "История ".repeat(if (manual) 50 else 1000)), current)
            val first = coordinator.prepare(id, users, answers, platform, force = manual, history = history) as CompactionOutcome.Compacted
            val restored = coordinator.prepare(id, users, answers, platform, history = history) as CompactionOutcome.Ready
            assertEquals(first.checkpoint.coveredTurnCount, restored.prepared.coveredTurnCount)
            for (prepared in listOf(first.prepared, restored.prepared)) {
                val ledger = prepared.turns.single { it.isToolHistory }
                assertTrue(sha in ledger.userMessage.content)
                assertEquals(current, prepared.turns.last().userMessage)
                assertEquals(TokenEstimator.estimateTurn(ledger), prepared.tokenBudget.toolEvidenceTokens)
                assertEquals(TokenEstimator.estimateTurns(prepared.turns) + prepared.tokenBudget.instructionTokens, prepared.tokenBudget.estimatedInputTokens)
            }
        }
    }
}
