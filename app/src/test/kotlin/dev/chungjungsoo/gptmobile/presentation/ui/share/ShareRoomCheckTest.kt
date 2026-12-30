package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.database.entity.AgentRun
import dev.chungjungsoo.gptmobile.data.database.entity.AgentRunStatus
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareRoomCheckTest {
    private fun room(id: Int) = ChatRoomV2(id, "chat", listOf("a"))

    private fun runWithStatus(status: String) = AgentRun("run", 7, 1, 2, "a", "provider", "model", status)

    @Test
    fun newDraftDoesNotQueryPersistedRuns() = runBlocking {
        val id = idleShareRoom(flowOf(room(-1), room(0))) { error("Unexpected query") }
        assertEquals(0, id)
    }

    @Test
    fun initialPlaceholderIsNotAnIdleChat() = runBlocking {
        val id = idleShareRoom(flowOf(room(-1), room(7))) { chatId ->
            assertEquals(7, chatId)
            flowOf(listOf(runWithStatus(AgentRunStatus.COMPLETED)))
        }
        assertEquals(7, id)
    }

    @Test
    fun queuedOrRunningWorkBlocksTransferEvenBeforeUiUpdates() = runBlocking {
        for (status in listOf(AgentRunStatus.QUEUED, AgentRunStatus.RUNNING)) {
            val runs = listOf(runWithStatus(AgentRunStatus.COMPLETED), runWithStatus(status))
            assertNull(idleShareRoom(flowOf(room(7))) { flowOf(runs) })
        }
    }
}
