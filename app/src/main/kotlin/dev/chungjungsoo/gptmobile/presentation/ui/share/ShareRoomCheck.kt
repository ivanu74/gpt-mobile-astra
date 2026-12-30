package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.database.entity.AgentRun
import dev.chungjungsoo.gptmobile.data.database.entity.AgentRunStatus
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

// A newly opened editor initially reports Idle, even before its Room observers
// have emitted. Wait for a real destination and check the first persisted snapshot.
internal suspend fun idleShareRoom(rooms: Flow<ChatRoomV2>, observeRuns: (Int) -> Flow<List<AgentRun>>): Int? {
    val id = rooms.first { it.id >= 0 }.id
    if (id == 0) return id
    val runs = observeRuns(id).first()
    return id.takeIf { runs.none { run -> run.status == AgentRunStatus.QUEUED || run.status == AgentRunStatus.RUNNING } }
}
