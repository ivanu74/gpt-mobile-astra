package dev.chungjungsoo.gptmobile.presentation.ui.setting

import android.content.ClipData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.repository.ToolErrorLog
import dev.chungjungsoo.gptmobile.presentation.common.SettingItem
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@HiltViewModel
class ToolErrorViewModel @Inject constructor(internal val log: ToolErrorLog) : ViewModel()

@Composable
internal fun ToolErrorSetting() {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.astra_tool_errors)
    SettingItem(
        title = title,
        description = stringResource(R.string.astra_tool_errors_summary),
        onItemClick = { open = true },
        showLeadingIcon = false,
        showTrailingIcon = true
    )
    if (!open) return
    val log = hiltViewModel<ToolErrorViewModel>().log
    val entries by log.entries.collectAsStateWithLifecycle(initialValue = emptyList())
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    fun perform(action: suspend () -> Unit) {
        failed = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (failed || entries == null) {
                    Text(stringResource(R.string.astra_tool_errors_failed), color = MaterialTheme.colorScheme.error)
                } else if (entries.isNullOrEmpty()) {
                    Text(stringResource(R.string.astra_tool_errors_empty))
                }
                for (entry in entries.orEmpty()) {
                    Text(entry, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        perform { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(title, entry))) }
                    }) { Text(stringResource(R.string.astra_tool_errors_copy)) }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.astra_tool_errors_close)) }
        },
        dismissButton = {
            TextButton(enabled = !entries.isNullOrEmpty(), onClick = { perform { log.clear() } }) {
                Text(stringResource(R.string.astra_tool_errors_clear))
            }
        }
    )
}
