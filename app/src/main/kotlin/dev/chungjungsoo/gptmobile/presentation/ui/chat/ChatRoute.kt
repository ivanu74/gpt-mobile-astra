package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.agent.ActiveAgentRun
import dev.chungjungsoo.gptmobile.data.agent.AgentRunCoordinator
import dev.chungjungsoo.gptmobile.data.model.AstraAudio
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import javax.inject.Inject
import kotlinx.coroutines.flow.flowOf

@HiltViewModel
class ManualCompactionViewModel @Inject constructor(coordinator: AgentRunCoordinator) : ViewModel() {
    internal val runs = coordinator.activeRuns
}

internal fun Collection<ActiveAgentRun>.isCompacting(chatId: Int): Boolean = any { it.chatId == chatId && it.isManualCompaction }

internal val LocalManualCompaction = compositionLocalOf { false }

@Composable
internal fun ChatRoute(
    onBackAction: () -> Unit,
    onNavigateToLocalModels: () -> Unit,
    chat: ChatViewModel = hiltViewModel(),
    compaction: ManualCompactionViewModel = hiltViewModel(),
    usage: ContextUsageViewModel = hiltViewModel()
) {
    val room by chat.chatRoom.collectAsStateWithLifecycle()
    val runs by compaction.runs.collectAsStateWithLifecycle()
    // A new conversation gets a real ID after its first send; do not use the original route argument.
    val active = runs.values.isCompacting(room.id)
    val settings by chat.chatContextState.collectAsStateWithLifecycle()
    val estimates by remember(chat, usage, active) {
        if (active) flowOf(emptyList()) else usage.observe(chat)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val meter = ContextMeterState(estimates, settings?.platform?.uid, chat::openChatContextSettings)
    val profiles by chat.enabledPlatformsInApp.collectAsStateWithLifecycle()
    val models by chat.chatPlatformModels.collectAsStateWithLifecycle()
    val audio = chat.enabledPlatformsInChat.isNotEmpty() && chat.enabledPlatformsInChat.all { uid ->
        profiles.firstOrNull { it.uid == uid }?.let { AstraAudio.supports(resolvePlatformModel(it, models)) } == true
    }
    val eligible = profiles.filter { it.uid in chat.enabledPlatformsInChat && ReplyVerbosity.supports(resolvePlatformModel(it, models)) }
    val verbosity = if (eligible.isNotEmpty() && room.id >= 0) chatVerbosity(room, eligible.map { it.uid }) else null
    CompositionLocalProvider(
        LocalManualCompaction provides active,
        LocalContextMeter provides meter,
        LocalAudioSupported provides audio,
        LocalChatVerbosity provides verbosity
    ) {
        Column(Modifier.fillMaxSize().then(if (active) Modifier.statusBarsPadding() else Modifier)) {
            if (active && settings == null) {
                CompactionProgress(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            }
            ChatScreen(chatViewModel = chat, onBackAction = onBackAction, onNavigateToLocalModels = onNavigateToLocalModels)
        }
    }
}

@Composable
internal fun CompactionProgress(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.chat_context_compacting), style = MaterialTheme.typography.bodyMedium)
    }
}
