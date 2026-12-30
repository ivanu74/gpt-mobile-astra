package dev.chungjungsoo.gptmobile.data.agent

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import dev.chungjungsoo.gptmobile.data.context.CompactionResult
import dev.chungjungsoo.gptmobile.data.context.CompactionStatus
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.ChatRepository
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualCompactionTest {
    private val platform = PlatformV2(uid = "p", name = "Test", compatibleType = ClientType.CUSTOM, apiUrl = "https://example.invalid", model = "m")
    private val repo = FakeRepository()
    private val coordinator = AgentRunCoordinator(ServiceContext(), repo)

    @Test
    fun simultaneousRequestsDoNotQueueBehindTheChatGate() = runBlocking {
        withTimeout(5_000L) {
            val attempts = coordinator.withChatGate(7) {
                val tasks = List(12) { index ->
                    async(Dispatchers.Default) { coordinator.compactContext(7, platform.copy(uid = "p$index")) }
                }.awaitAll()
                assertEquals(1, tasks.count { !it.isCompleted })
                assertTrue(coordinator.activeRuns.value.values.single().isManualCompaction)
                assertEquals(0, repo.calls.get())
                tasks
            }
            repo.release.complete(Unit)
            val results = attempts.awaitAll()
            assertEquals(1, results.count { it.status == CompactionStatus.SUCCESS })
            assertEquals(11, results.count { it.status == CompactionStatus.FAILED })
            assertEquals(1, repo.calls.get())
            coordinator.activeRuns.first { it.isEmpty() }
            assertEquals(CompactionStatus.SUCCESS, coordinator.compactContext(7, platform).await().status)
        }
    }

    @Test
    fun otherChatsAreIndependentAndCancellationReleasesOnlyTheOwner() = runBlocking {
        withTimeout(5_000L) {
            val first = coordinator.compactContext(7, platform)
            repo.entered.await()
            val second = coordinator.compactContext(8, platform)
            assertTrue(coordinator.hasActiveRuns(8))
            assertEquals(CompactionStatus.FAILED, coordinator.compactContext(7, platform).await().status)
            first.cancelAndJoin()
            coordinator.activeRuns.first { runs -> runs.values.none { it.chatId == 7 } }
            assertTrue(coordinator.hasActiveRuns(8))
            repo.release.complete(Unit)
            assertEquals(CompactionStatus.SUCCESS, second.await().status)
            assertEquals(CompactionStatus.SUCCESS, coordinator.compactContext(7, platform).await().status)
        }
    }

    @Test
    fun failureDoesNotLeaveAStaleReservation() = runBlocking {
        withTimeout(5_000L) {
            repo.release.complete(Unit)
            repo.fail = true
            val failure = runCatching { coordinator.compactContext(7, platform).await() }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            coordinator.activeRuns.first { it.isEmpty() }
            repo.fail = false
            assertEquals(CompactionStatus.SUCCESS, coordinator.compactContext(7, platform).await().status)
        }
    }

    @Test
    fun activeReplyPreventsManualCompaction() = runBlocking {
        withTimeout(5_000L) {
            val message = MessageV2(chatId = 7, content = "", platformType = platform.uid)
            coordinator.start(listOf(AgentRunRequest("run", 7, message, platform, emptyList(), emptyList())))
            repo.replyEntered.await()
            try {
                assertFalse(coordinator.activeRuns.value.values.single().isManualCompaction)
                assertEquals(CompactionStatus.FAILED, coordinator.compactContext(7, platform).await().status)
                assertEquals(0, repo.calls.get())
            } finally {
                repo.release.complete(Unit)
            }
            coordinator.activeRuns.first { it.isEmpty() }
            Unit
        }
    }

    private class ServiceContext : ContextWrapper(null) {
        override fun startService(service: Intent?): ComponentName? = null
        override fun startForegroundService(service: Intent?): ComponentName? = null
    }

    private class FakeRepository : ChatRepository by unusedRepository() {
        val entered = CompletableDeferred<Unit>()
        val replyEntered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()

        @Volatile
        var fail = false

        override suspend fun compactNow(chatId: Int, platform: PlatformV2): CompactionResult {
            calls.incrementAndGet()
            entered.complete(Unit)
            release.await()
            check(!fail) { "Test failure" }
            return CompactionResult(CompactionStatus.SUCCESS, "Done")
        }

        override suspend fun markAgentRunRunning(runId: String, startedAt: Long): Boolean {
            replyEntered.complete(Unit)
            release.await()
            return false
        }
    }
}

private fun unusedRepository(): ChatRepository = Proxy.newProxyInstance(
    ChatRepository::class.java.classLoader,
    arrayOf(ChatRepository::class.java)
) { _, method, _ -> error("Unexpected call: ${method.name}") } as ChatRepository
