package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.data.context.ContextBase
import dev.chungjungsoo.gptmobile.data.context.ContextUsage
import dev.chungjungsoo.gptmobile.data.context.ModelCapacityResolution
import dev.chungjungsoo.gptmobile.data.context.ModelCapacityResolver
import dev.chungjungsoo.gptmobile.data.context.RoomCompactionStore
import dev.chungjungsoo.gptmobile.data.context.draftTokens
import dev.chungjungsoo.gptmobile.data.context.estimateContextBase
import dev.chungjungsoo.gptmobile.data.context.localDefinitions
import dev.chungjungsoo.gptmobile.data.context.storedWindow
import dev.chungjungsoo.gptmobile.data.database.dao.CompactionDao
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEvent
import dev.chungjungsoo.gptmobile.data.datastore.WebSearchStore
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.model.applyChatThinkingEffort
import dev.chungjungsoo.gptmobile.data.repository.ModelCatalogRepository
import dev.chungjungsoo.gptmobile.data.repository.ToolConnectionRepository
import dev.chungjungsoo.gptmobile.di.DeviceSocModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

@HiltViewModel
class ContextUsageViewModel @Inject constructor(
    dao: CompactionDao,
    catalog: ModelCatalogRepository,
    @param:DeviceSocModel device: String,
    private val tools: ToolConnectionRepository,
    private val search: WebSearchStore
) : ViewModel() {
    private val store = RoomCompactionStore(dao)
    private val localCapacity = ModelCapacityResolver(store, catalog, device)

    private data class Session(val chatId: Int, val profiles: List<PlatformV2>)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    internal fun observe(chat: ChatViewModel): Flow<List<ContextUsage>> {
        val session = combine(chat.chatRoom, chat.platformsInApp, chat.chatPlatformModels, chat.loadingStates, chat.isContextBusy) { room, profiles, models, loading, busy ->
            if (busy || room.id < 0 || loading.any { it != ChatViewModel.LoadingState.Idle }) return@combine null
            Session(
                room.id,
                chat.enabledPlatformsInChat.mapNotNull { uid ->
                    val profile = profiles.firstOrNull { it.uid == uid } ?: return@mapNotNull null
                    applyChatThinkingEffort(resolvePlatformModel(profile, models), room.thinkingEffort)
                }
            )
        }.distinctUntilChanged()
        val draft = combine(snapshotFlow { chat.question.text }.debounce(150), chat.selectedAttachments) { text, files ->
            draftTokens(text.toString(), files.filter { it.status == ChatAttachmentDraft.Status.Ready }.mapNotNull { it.attachment })
        }.distinctUntilChanged()
        // Pause during streaming. Reopening the flow after a run or settings save also reloads Room checkpoints and limits.
        return session.flatMapLatest { current ->
            if (current == null || current.profiles.isEmpty()) return@flatMapLatest flowOf(emptyList<ContextUsage>())
            val bases = combine(chat.groupedMessages, chat.toolEventsByRun) { messages, events -> messages to events }
                .debounce(80)
                .mapLatest { (messages, events) ->
                    current.profiles.mapNotNull { base(current.chatId, it, messages, events) }
                }
            val hostedSearch = combine(current.profiles.map { profile -> search.enabled(profile).map { profile.uid to it } }) { it.toMap() }
            combine(bases, draft, hostedSearch) { history, tokens, enabled ->
                history.map { it.withDraft(tokens, enabled[it.uid] == true) }
            }
        }.flowOn(Dispatchers.Default)
    }

    private suspend fun base(
        chatId: Int,
        profile: PlatformV2,
        messages: ChatViewModel.GroupedMessages,
        events: Map<String, List<ToolEvent>>
    ): ContextBase? = try {
        val window = if (profile.compatibleType == ClientType.LITERT_LM) {
            (localCapacity.resolve(profile) as? ModelCapacityResolution.Known)?.capacity?.effectiveContextWindowTokens
        } else {
            storedWindow(profile, store.getCapacity(profile.uid, profile.apiUrl, profile.model))
        }
        estimateContextBase(
            profile,
            window,
            messages.userMessages,
            messages.assistantMessages,
            events,
            localDefinitions(tools.listBindingsWithConnections(profile.uid)),
            if (chatId > 0) store.getCheckpoint(chatId, profile.uid) else null
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A missing local estimate must not block composing or sending with other profiles.
        null
    }
}
