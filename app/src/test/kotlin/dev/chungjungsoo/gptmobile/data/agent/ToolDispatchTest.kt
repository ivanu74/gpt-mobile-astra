package dev.chungjungsoo.gptmobile.data.agent

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimit
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimitStore
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolDispatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun savedLimitOneStartsFourCallsInOrderOnlyAfterEachPreviousCommit() = runTest {
        val data = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "limits.preferences_pb") }
        AgentLimitStore(data).save(AgentLimit.entries.associateWith { it.default } + (AgentLimit.PARALLEL to 1))
        val limits = AgentLimitStore(data).snapshot()
        val log = mutableListOf<String>()
        val lookup = tool { id ->
            log += "execute$id"
            delay(10)
            result(id)
        }
        AgentRunner(limits).run(session(4), listOf(lookup)) { call ->
            ToolCompletion {
                delay(5)
                assertEquals(call.callId, it.callId)
                log += "saved${it.callId}"
            }
        }.collect {
            when (it) {
                is AgentRunEvent.ToolStarted -> log += "start${it.call.callId}"
                is AgentRunEvent.ToolFinished -> log += "finish${it.call.callId}"
                else -> Unit
            }
        }
        assertEquals((0..3).flatMap { listOf("start$it", "execute$it", "saved$it", "finish$it") }, log)
    }

    @Test
    fun fasterSecondCallFreesASlotAndCompactionStillSeesTheOriginalOrder() = runTest {
        val saved = mutableListOf<String>()
        val runner = AgentRunner(AgentRunLimits(maxConcurrentTools = 2)) { exchanges ->
            assertEquals(listOf("1", "2", "0"), saved)
            assertEquals(listOf("0", "1", "2"), exchanges.single().results.map { it.callId })
            exchanges
        }
        val lookup = tool { id ->
            delay(if (id == "0") 100 else 10)
            result(id)
        }
        val events = runner.run(session(3), listOf(lookup)) { call ->
            ToolCompletion { saved += call.callId }
        }.toList()
        assertEquals(listOf("1", "2", "0"), events.filterIsInstance<AgentRunEvent.ToolFinished>().map { it.result.callId })
        assertEquals(AgentRunEvent.Provider(ProviderEvent.Completed), events.last())
    }

    @Test
    fun cancelDuringLocalCommitKeepsReturnedResultAndNeverStartsQueuedCalls() = runTest {
        val committing = CompletableDeferred<Unit>()
        val saved = mutableListOf<String>()
        val started = mutableListOf<String>()
        val events = mutableListOf<AgentRunEvent>()
        val lookup = tool { id ->
            started += id
            if (id != "0") awaitCancellation()
            result(id)
        }
        val job = launch {
            AgentRunner(AgentRunLimits(maxConcurrentTools = 2)).run(session(4), listOf(lookup)) {
                ToolCompletion {
                    committing.complete(Unit)
                    delay(10)
                    saved += it.callId
                }
            }.toList(events)
        }
        committing.await()
        job.cancelAndJoin()
        assertEquals(listOf("0"), saved)
        assertEquals(listOf("0", "1"), started)
        assertFalse(events.contains(AgentRunEvent.Provider(ProviderEvent.Completed)))
    }

    @Test
    fun runTimeoutKeepsPreviousSuccessAndFailureWithoutStartingLastCall() = runTest {
        val saved = mutableListOf<AgentToolResult>()
        val lookup = tool { id ->
            when (id) {
                "0" -> result(id)
                "1" -> error("fixture failure")
                else -> awaitCancellation()
            }
        }
        val runner = AgentRunner(AgentRunLimits(maxConcurrentTools = 1, runTimeoutMillis = 100))
        val events = runner.run(session(4), listOf(lookup)) { ToolCompletion { saved += it } }.toList()
        assertEquals(listOf("0", "1", "2"), events.filterIsInstance<AgentRunEvent.ToolStarted>().map { it.call.callId })
        assertEquals(listOf(false, true), saved.map { it.isError })
        assertTrue((events.last() as AgentRunEvent.Provider).event is ProviderEvent.Failed)
    }

    private fun session(count: Int) = object : AgentProviderSession {
        override fun streamRound(tools: List<AgentToolDefinition>, exchanges: List<AgentToolExchange>) = flow<ProviderEvent> {
            if (exchanges.isEmpty()) {
                repeat(count) { emit(ProviderEvent.ToolCall(it.toString(), "lookup", JsonObject(emptyMap()))) }
            } else {
                val exchange = exchanges.single()
                assertEquals(count, exchange.results.size)
                assertEquals(exchange.calls.map { it.callId }, exchange.results.map { it.callId })
            }
            emit(ProviderEvent.Completed)
        }
    }

    private fun tool(block: suspend (String) -> AgentToolResult) = object : AgentTool {
        override val definition = AgentToolDefinition("lookup", "Read", JsonObject(emptyMap()))
        override suspend fun execute(callId: String, arguments: JsonObject) = block(callId)
    }

    private fun result(id: String) = AgentToolResult(id, ToolResultContent.Text("ok"), false)
}
