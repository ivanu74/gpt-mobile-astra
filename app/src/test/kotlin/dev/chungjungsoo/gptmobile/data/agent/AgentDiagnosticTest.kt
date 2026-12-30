package dev.chungjungsoo.gptmobile.data.agent

import dev.chungjungsoo.gptmobile.util.ApiStateFlowOutcome
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentDiagnosticTest {
    @Test
    fun failedRoundDoesNotContaminateFallback() {
        val diagnostic = AgentDiagnostic()
        diagnostic.http(400)
        assertNull(diagnostic.line)
        diagnostic.providerFailed()
        assertEquals("GENERATION_HTTP status=400", diagnostic.line)
        diagnostic.beginRound()
        diagnostic.http(200)
        diagnostic.providerFailed()
        assertNull(diagnostic.line)
    }

    @Test
    fun wrappedTimeoutDoesNotExposeExceptionText() = runTest {
        val diagnostic = AgentDiagnostic()
        withContext(diagnostic) {
            generationTimeout(IOException("private host", SocketTimeoutException("private credentials")))
        }
        assertNull(diagnostic.line)
        diagnostic.providerFailed()
        assertEquals("GENERATION_TIMEOUT cause=SOCKET_TIMEOUT", diagnostic.line)
    }

    @Test
    fun userCancellationIsNotATimeout() = runTest {
        val diagnostic = AgentDiagnostic()
        val cancelled = CancellationException("stop")
        val failure = runCatching {
            collectGenerationOutcome(timeoutMessage = "timeout", diagnostic = diagnostic) {
                generationHttpFailure(400)
                throw cancelled
            }
        }.exceptionOrNull()
        // Coroutine stack trace recovery can copy the exception and retain the original as its cause.
        assertTrue(failure is CancellationException)
        assertEquals(cancelled.message, failure?.message)
        assertTrue(generateSequence(failure) { it.cause }.take(8).any { it === cancelled })
        assertNull(diagnostic.line)
    }

    @Test
    fun outerDeadlineReplacesPendingFailure() = runTest {
        val diagnostic = AgentDiagnostic()
        val outcome = collectGenerationOutcome(100L, "timeout", diagnostic) {
            generationHttpFailure(503)
            awaitCancellation()
        }
        assertEquals(ApiStateFlowOutcome.Failed("timeout"), outcome)
        assertEquals("AGENT_RUN_TIMEOUT limitMs=100", diagnostic.line)
    }

    @Test
    fun limitsStopTheBatchBeforeExecutionAndReportOnlyTheLimit() = runTest {
        val session = object : AgentProviderSession {
            override fun streamRound(tools: List<AgentToolDefinition>, exchanges: List<AgentToolExchange>) = flow<ProviderEvent> {
                repeat(2) { emit(ProviderEvent.ToolCall("private_$it", "private_tool", JsonObject(emptyMap()))) }
                emit(ProviderEvent.Completed)
            }
        }
        val cases = listOf(
            AgentRunLimits(maxRounds = 1) to "AGENT_ROUND_LIMIT limit=1",
            AgentRunLimits(maxToolCalls = 1) to "AGENT_TOOL_LIMIT limit=1"
        )
        for ((limits, expected) in cases) {
            val diagnostic = AgentDiagnostic()
            val events = withContext(diagnostic) { AgentRunner(limits).run(session, emptyList()).toList() }
            assertTrue(events.none { it is AgentRunEvent.ToolStarted })
            assertEquals(expected, diagnostic.line)
        }
    }
}
