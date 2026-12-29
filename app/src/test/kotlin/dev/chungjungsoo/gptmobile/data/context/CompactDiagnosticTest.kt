package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.network.CompactResponseFailure
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactDiagnosticTest {
    @Test
    fun nativeStatusSurvivesTextFailureWithoutLoggingServerContent() {
        val diagnostic = CompactDiagnostic(CompactMode.MID_RUN, 4096)
        assertNull(diagnostic.line())
        diagnostic.nativeFailure(CompactResponseFailure(400))
        assertTrue(checkNotNull(diagnostic.line()).contains("recovered=true http=400"))
        diagnostic.problem = CompactProblem.SUMMARY_OVER_BUDGET
        val line = checkNotNull(diagnostic.line())
        assertTrue(line.startsWith("COMPACTION_SUMMARY_OVER_BUDGET"))
        assertTrue("native=HTTP recovered=false http=400" in line)
    }

    @Test
    fun timeoutReportsOnlyTheAllowlistedReason() {
        val diagnostic = CompactDiagnostic(CompactMode.MANUAL, 4096)
        diagnostic.nativeFailure(SocketTimeoutException("private host and request"))
        assertEquals(NativeState.TIMEOUT, diagnostic.native)
        assertFalse("private" in checkNotNull(diagnostic.line()))
    }
}
