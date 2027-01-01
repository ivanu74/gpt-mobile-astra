package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import dev.chungjungsoo.gptmobile.presentation.ui.setting.VerbosityViewModel
import dev.chungjungsoo.gptmobile.presentation.ui.setting.verbosityLabel
import kotlinx.coroutines.flow.combine

internal class ChatVerbosity(
    val selected: ReplyVerbosity?,
    val inherited: String,
    val effective: String,
    val select: (ReplyVerbosity?) -> Unit
)

internal val LocalChatVerbosity = compositionLocalOf<ChatVerbosity?> { null }

@Composable
internal fun chatVerbosity(room: ChatRoomV2, uids: List<String>): ChatVerbosity? {
    val model = hiltViewModel<VerbosityViewModel>()
    val context = LocalContext.current.applicationContext
    val draft = room.draftVerbosity.takeIf { room.id == 0 }
    if (room.id <= 0 && draft == null) return null
    val selection by remember(model, room.id, draft, uids) {
        val override = draft ?: model.store.chat(room.id)
        combine(override, combine(uids.map { model.store.profile(it) }) { it.distinct() }) { value, defaults -> value to defaults }
    }.collectAsStateWithLifecycle(initialValue = null)
    val (selected, defaults) = selection ?: return null
    val inherited = if (defaults.size == 1) verbosityLabel(defaults.single()) else stringResource(R.string.thinking_effort_mixed)
    return ChatVerbosity(selected, inherited, selected?.let { verbosityLabel(it) } ?: inherited) { value ->
        if (draft != null) {
            draft.value = value
        } else {
            model.save({ Toast.makeText(context, R.string.astra_save_failed, Toast.LENGTH_LONG).show() }) {
                saveChat(room.id, value)
            }
        }
    }
}
