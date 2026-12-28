package dev.chungjungsoo.gptmobile.data.agent

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimit
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimitStore
import java.io.File
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentLimitTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun ninthRoundCompletesAndLowerLimitPreventsLastToolExecution() = runTest {
        val args = JsonObject(emptyMap())
        val tool = object : AgentTool {
            override val definition = AgentToolDefinition("lookup", "Read", args)
            override suspend fun execute(callId: String, arguments: JsonObject) = AgentToolResult(callId, ToolResultContent.Text("ok"), false)
        }
        val session = object : AgentProviderSession {
            override fun streamRound(tools: List<AgentToolDefinition>, exchanges: List<AgentToolExchange>) = flow<ProviderEvent> {
                if (exchanges.size < 8) emit(ProviderEvent.ToolCall(exchanges.size.toString(), "lookup", args))
                emit(ProviderEvent.Completed)
            }
        }
        val events = AgentRunner().run(session, listOf(tool)).toList()
        assertEquals(8, events.filterIsInstance<AgentRunEvent.ToolFinished>().size)
        assertEquals(AgentRunEvent.Provider(ProviderEvent.Completed), events.last())
        val limited = AgentRunner(AgentRunLimits(maxRounds = 8)).run(session, listOf(tool)).toList()
        assertEquals(7, limited.filterIsInstance<AgentRunEvent.ToolStarted>().size)
        assertTrue((limited.last() as AgentRunEvent.Provider).event is ProviderEvent.Failed)
    }

    @Test
    fun settingsAreBoundedAndResetDoesNotChangeExistingSnapshot() = runTest {
        val data = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "limits.preferences_pb") }
        val store = AgentLimitStore(data)
        val defaults = AgentRunLimits(1_800_000L, 32, 128, 4, 120_000L, 262_144)
        assertEquals(defaults, store.snapshot())
        val max = AgentLimit.entries.associateWith { it.range.last }
        store.save(max)
        val active = AgentLimitStore(data).snapshot()
        assertTrue(runCatching { store.save(max + (AgentLimit.CALLS to 513)) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(active, store.snapshot())
        store.save(AgentLimit.entries.associateWith { it.default })
        assertEquals(defaults, store.snapshot())
        assertEquals(AgentRunLimits(7_200_000L, 128, 512, 16, 600_000L, 2_097_152), active)
    }
}
