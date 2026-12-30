package dev.chungjungsoo.gptmobile.presentation.ui.chat

import dev.chungjungsoo.gptmobile.data.agent.ActiveAgentRun
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualCompactionVisibilityTest {
    @Test
    fun progressFollowsTheSavedChatNotTheProfileOrAnOrdinaryReply() {
        val runs = listOf(ActiveAgentRun("a", 7, "p", isManualCompaction = true), ActiveAgentRun("b", 8, "p"))
        assertTrue(runs.isCompacting(7))
        assertFalse(runs.isCompacting(8))
        assertFalse(runs.isCompacting(0))
        assertFalse(runs.drop(1).isCompacting(7))
    }
}
