package dev.chungjungsoo.gptmobile.presentation.ui.share

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.presentation.common.Route
import dev.chungjungsoo.gptmobile.presentation.ui.chat.ChatViewModel
import dev.chungjungsoo.gptmobile.presentation.ui.home.SelectPlatformDialog
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow

private const val SHARE_TARGET = "astra.share.target"

// A new back stack entry must not inherit the previous screen's RESUMED value
// while its own transition is still running.
@Composable
internal fun shareScreenReady(states: StateFlow<Lifecycle.State>): Boolean = key(states) {
    states.collectAsStateWithLifecycle().value == Lifecycle.State.RESUMED
}

@Composable
internal fun ShareHost(nav: NavHostController, model: ShareViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    if (state is ShareState.Idle) return
    val current by nav.currentBackStackEntryAsState()
    val entry = current ?: return
    val route = entry.destination.route
    if (route == Route.GET_STARTED || route == Route.MIGRATE_V2 || route?.startsWith("setup_") == true) return
    if (nav.currentBackStackEntry !== entry || !shareScreenReady(entry.lifecycle.currentStateFlow)) return
    val chat = if (route == Route.CHAT_ROOM) hiltViewModel<ChatViewModel>(entry) else null
    when (val displayed = state) {
        ShareState.Idle -> Unit
        ShareState.Importing -> ShareProgress(model::cancel)
        is ShareState.Applying -> ShareProgress(null)
        is ShareState.Failed -> AlertDialog(
            onDismissRequest = model::cancel,
            text = { Text(stringResource(displayed.message)) },
            confirmButton = { TextButton(onClick = model::cancel) { Text(stringResource(R.string.close)) } }
        )

        is ShareState.Ready -> {
            if (displayed.profiles.isEmpty()) {
                LaunchedEffect(displayed) { model.destinations(displayed) }
                ShareProgress(model::cancel)
            } else {
                ShareDestinations(displayed, chat, model::cancel) { id, profiles ->
                    if (model.state.value === displayed && nav.currentBackStackEntry === entry) {
                        val destination = if (id == null) entry else nav.openShareChat(id, profiles)
                        if (destination != null) {
                            val key = UUID.randomUUID().toString()
                            destination.savedStateHandle[SHARE_TARGET] = key
                            model.target(displayed, key)
                        }
                    }
                }
            }
        }

        is ShareState.Target -> {
            if (chat == null || entry.savedStateHandle.get<String>(SHARE_TARGET) != displayed.key) {
                LaunchedEffect(displayed) { model.back(displayed) }
            } else {
                ShareTransfer(model, displayed, chat) {
                    nav.currentBackStackEntry === entry && entry.lifecycle.currentState == Lifecycle.State.RESUMED
                }
            }
        }
    }
}

private fun NavHostController.openShareChat(id: Int, profiles: List<String>): NavBackStackEntry? {
    val route = Route.CHAT_ROOM.replace("{chatRoomId}", id.toString()).replace("{enabledPlatforms}", profiles.joinToString(","))
    navigate(route)
    return currentBackStackEntry?.takeIf { it.destination.route == Route.CHAT_ROOM && it.arguments?.getInt("chatRoomId") == id }
}

@Composable
private fun ShareTransfer(model: ShareViewModel, target: ShareState.Target, chat: ChatViewModel, current: () -> Boolean) {
    val attachments by chat.selectedAttachments.collectAsStateWithLifecycle()
    val hasDraft = chat.question.text.isNotEmpty() || attachments.isNotEmpty()
    when {
        !chat.acceptsShare() -> AlertDialog(
            onDismissRequest = model::cancel,
            text = { Text(stringResource(R.string.astra_share_busy)) },
            confirmButton = { TextButton(onClick = { model.back(target) }) { Text(stringResource(R.string.go_back)) } },
            dismissButton = { TextButton(onClick = model::cancel) { Text(stringResource(R.string.cancel)) } }
        )

        hasDraft -> AlertDialog(
            onDismissRequest = model::cancel,
            title = { Text(stringResource(R.string.astra_share_existing)) },
            text = { Text(stringResource(R.string.astra_share_append_question)) },
            confirmButton = {
                TextButton(onClick = { model.apply(target, chat, true, current) }) { Text(stringResource(R.string.astra_share_append)) }
            },
            dismissButton = {
                TextButton(onClick = model::cancel) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = { model.back(target) }) { Text(stringResource(R.string.astra_share_another)) }
            }
        )

        else -> LaunchedEffect(target) { model.apply(target, chat, false, current) }
    }
}

@Composable
private fun ShareProgress(cancel: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = { cancel?.invoke() },
        title = { Text(stringResource(R.string.astra_share_importing)) },
        text = { CircularProgressIndicator() },
        confirmButton = {
            if (cancel != null) TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareDestinations(
    ready: ShareState.Ready,
    chat: ChatViewModel?,
    cancel: () -> Unit,
    select: (Int?, List<String>) -> Unit
) {
    val context = LocalContext.current
    val profiles = ready.profiles
    var chooseProfiles by remember(ready) { mutableStateOf(false) }
    var selected by remember(ready) { mutableStateOf(List(profiles.size) { false }) }
    if (chooseProfiles) {
        SelectPlatformDialog(
            platforms = profiles,
            selectedPlatforms = selected,
            onDismissRequest = { chooseProfiles = false },
            onConfirmation = { select(0, it) },
            onPlatformSelect = { idx -> selected = selected.mapIndexed { i, value -> if (i == idx) !value else value } }
        )
        return
    }
    val room = chat?.chatRoom?.collectAsStateWithLifecycle()?.value
    fun existing(id: Int?, ids: List<String>) {
        when {
            !canShareTo(ids, profiles) -> {
                val reason = if (ready.draft.document) R.string.astra_share_document else R.string.astra_share_profiles
                Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
            }

            else -> select(id, ids)
        }
    }
    ModalBottomSheet(onDismissRequest = cancel) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.astra_share_title), style = MaterialTheme.typography.titleLarge)
            if (ready.draft.text.isNotEmpty()) {
                Text(ready.draft.text.take(400), Modifier.padding(vertical = 8.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            ready.draft.file?.let { file ->
                Text(file.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(Formatter.formatShortFileSize(context, file.sizeBytes), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.astra_share_hint), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = {
                if (profiles.size == 1) select(0, listOf(profiles.single().uid)) else chooseProfiles = true
            }) { Text(stringResource(R.string.new_chat)) }
            if (chat != null && room != null && room.id >= 0) {
                ListItem(
                    modifier = Modifier.clickable { existing(null, chat.enabledPlatformsInChat) },
                    headlineContent = { Text(stringResource(R.string.astra_share_current)) },
                    supportingContent = { Text(room.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
            val recent = recentShares(ready.chats, room?.id)
            if (recent.isNotEmpty()) Text(stringResource(R.string.astra_share_recent), style = MaterialTheme.typography.labelLarge)
            recent.forEach { destination ->
                ListItem(
                    modifier = Modifier.clickable { existing(destination.id, destination.enabledPlatform) },
                    headlineContent = {
                        Text(destination.title.ifBlank { "#${destination.id}" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                )
            }
            TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}
