package dev.chungjungsoo.gptmobile.presentation.ui.share

import android.content.Intent
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.repository.ChatRepository
import dev.chungjungsoo.gptmobile.data.repository.SettingRepository
import dev.chungjungsoo.gptmobile.presentation.StartupRecoveryGate
import dev.chungjungsoo.gptmobile.presentation.ui.chat.ChatAttachmentDraft
import dev.chungjungsoo.gptmobile.presentation.ui.chat.ChatViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface ShareState {
    data object Idle : ShareState
    data object Importing : ShareState
    class Failed(val message: Int) : ShareState
    class Ready(val draft: ShareDraft, val chats: List<ChatRoomV2>, val profiles: List<PlatformV2>) : ShareState
    class Target(val ready: Ready, val key: String) : ShareState
    class Applying(val target: Target) : ShareState
}

@HiltViewModel
internal class ShareViewModel @Inject constructor(
    private val importer: ShareImporter,
    private val chats: ChatRepository,
    private val settings: SettingRepository
) : ViewModel() {
    private val mutable = MutableStateFlow<ShareState>(ShareState.Idle)
    val state = mutable.asStateFlow()
    private var work: Job? = null
    private var pending: ShareDraft? = null

    fun receive(intent: Intent): Boolean {
        if (mutable.value !is ShareState.Idle) return false
        mutable.value = ShareState.Importing
        work = viewModelScope.launch {
            var staged: ShareDraft? = null
            try {
                StartupRecoveryGate.await()
                withContext(Dispatchers.IO) {
                    val payload = intent.readShare()
                    importer.sweepPreviousProcess()
                    staged = importer.stage(payload)
                }
                pending = staged
                staged = null
                mutable.value = ShareState.Ready(checkNotNull(pending), emptyList(), emptyList())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A late exception from a cancelled stream must not replace a newer share.
                ensureActive()
                val message = when (error) {
                    is MultipleSharedFiles -> R.string.astra_share_multiple
                    is ShareTooLarge -> R.string.astra_share_size
                    else -> R.string.astra_share_invalid
                }
                mutable.value = ShareState.Failed(message)
            } finally {
                staged?.let { unused -> withContext(NonCancellable + Dispatchers.IO) { importer.discard(unused) } }
            }
        }
        return true
    }

    // Do not load chat destinations until startup recovery, migration and setup have finished.
    suspend fun destinations(initial: ShareState.Ready) {
        if (mutable.value !== initial || initial.profiles.isNotEmpty()) return
        try {
            val options = withContext(Dispatchers.IO) {
                val profiles = shareProfiles(settings.fetchPlatformV2s(), initial.draft.document)
                ShareState.Ready(initial.draft, chats.fetchChatListV2(), profiles)
            }
            if (mutable.value !== initial) return
            if (options.profiles.isEmpty()) {
                fail(if (initial.draft.document) R.string.astra_share_document else R.string.astra_share_profiles)
            } else {
                mutable.value = options
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (mutable.value === initial) fail(R.string.astra_share_invalid)
        }
    }

    fun target(ready: ShareState.Ready, key: String): Boolean = mutable.compareAndSet(ready, ShareState.Target(ready, key))

    fun back(target: ShareState.Target) {
        mutable.compareAndSet(target, target.ready)
    }

    fun apply(target: ShareState.Target, chat: ChatViewModel, confirmed: Boolean, stillCurrent: () -> Boolean) {
        val applying = ShareState.Applying(target)
        if (!mutable.compareAndSet(target, applying)) return
        work = viewModelScope.launch {
            val draft = target.ready.draft
            val attachments = chat.selectedAttachments.value
            val original = chat.question.text.toString()
            var promoted: ShareDraft? = null
            try {
                val profiles = withTimeoutOrNull(5000L) { chat.enabledPlatformsInApp.first { it.isNotEmpty() } }.orEmpty()
                if (!canShareTo(chat.enabledPlatformsInChat, shareProfiles(profiles, draft.document))) {
                    fail(if (draft.document) R.string.astra_share_document else R.string.astra_share_profiles)
                    return@launch
                }
                val fits = withContext(Dispatchers.IO) {
                    draft.file?.let { fitsDraft(attachments, it.sizeBytes) } ?: true
                }
                if (!fits) {
                    fail(R.string.astra_share_size)
                    return@launch
                }
                val roomId = withTimeoutOrNull(5000L) { idleShareRoom(chat.chatRoom, chats::observeAgentRuns) }
                if (roomId == null || !chat.acceptsShare()) {
                    fail(R.string.astra_share_busy)
                    return@launch
                }
                withContext(Dispatchers.IO) { promoted = importer.promote(draft) }
                val item = checkNotNull(promoted)
                if (!stillCurrent() ||
                    chat.chatRoom.value.id != roomId ||
                    !chat.acceptsShare() ||
                    chat.selectedAttachments.value != attachments ||
                    !chat.question.text.contentEquals(original) ||
                    (!confirmed && (original.isNotEmpty() || attachments.isNotEmpty()))
                ) {
                    fail(R.string.astra_share_busy)
                    return@launch
                }
                // No suspension from the final checks to the hand-off. Never call askQuestion.
                val merged = appendShare(original, item.text)
                val file = item.file
                if (file != null) {
                    if (item.document) {
                        check(chat.addSelectedDocument(file))
                    } else {
                        chat.addSelectedFile(file.localFilePath)
                    }
                }
                pending = null
                promoted = null
                if (merged != original) chat.question.setTextAndPlaceCursorAtEnd(merged)
                mutable.value = ShareState.Idle
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                fail(R.string.astra_share_invalid)
            } finally {
                promoted?.let { unused -> withContext(NonCancellable + Dispatchers.IO) { importer.discard(unused) } }
            }
        }
    }

    fun cancel() {
        work?.cancel()
        release()
        mutable.value = ShareState.Idle
    }

    private fun fail(message: Int) {
        release()
        mutable.value = ShareState.Failed(message)
    }

    private fun release() {
        val unused = pending ?: return
        pending = null
        viewModelScope.launch(NonCancellable + Dispatchers.IO) { importer.discard(unused) }
    }

    override fun onCleared() {
        release()
        super.onCleared()
    }
}

internal fun ChatViewModel.acceptsShare(): Boolean = !isContextBusy.value &&
    chatContextState.value == null &&
    messageEditSession.value == null &&
    loadingStates.value.all { it == ChatViewModel.LoadingState.Idle } &&
    selectedAttachments.value.all { it.status == ChatAttachmentDraft.Status.Ready }
