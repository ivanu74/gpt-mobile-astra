package dev.chungjungsoo.gptmobile.presentation.ui.setting

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimit
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimitStore
import dev.chungjungsoo.gptmobile.presentation.common.SettingItem
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@HiltViewModel
class AgentLimitViewModel @Inject constructor(private val store: AgentLimitStore) : ViewModel() {
    internal val values = store.values.catch {
        if (it !is IOException) throw it
        emit(emptyMap())
    }

    internal suspend fun save(settings: Map<AgentLimit, Int>) = store.save(settings)
}

@Composable
internal fun AgentLimitSetting() {
    val model = hiltViewModel<AgentLimitViewModel>()
    val values by model.values.collectAsStateWithLifecycle(initialValue = null)
    val saved = values ?: return
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.astra_agent_limits)
    SettingItem(
        title = title,
        description = if (saved.isEmpty()) {
            stringResource(R.string.astra_limits_error)
        } else {
            stringResource(R.string.astra_limits_summary, saved.getValue(AgentLimit.ROUNDS), saved.getValue(AgentLimit.CALLS))
        },
        enabled = saved.isNotEmpty(),
        onItemClick = { open = true },
        showTrailingIcon = true,
        showLeadingIcon = false
    )
    if (!open || saved.isEmpty()) return
    var draft by remember { mutableStateOf(saved.mapValues { it.value.toString() }) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val valid = draft.all { (field, text) -> text.toIntOrNull()?.let { it in field.range } == true }
    AlertDialog(
        title = { Text(title) },
        onDismissRequest = { if (!saving) open = false },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.astra_limits_warning))
                for (field in AgentLimit.entries) {
                    val label = when (field) {
                        AgentLimit.ROUNDS -> R.string.astra_limit_rounds
                        AgentLimit.CALLS -> R.string.astra_limit_calls
                        AgentLimit.PARALLEL -> R.string.astra_limit_parallel
                        AgentLimit.MINUTES -> R.string.astra_limit_minutes
                        AgentLimit.SECONDS -> R.string.astra_limit_seconds
                        AgentLimit.KIB -> R.string.astra_limit_kib
                    }
                    val text = draft.getValue(field)
                    OutlinedTextField(
                        value = text,
                        onValueChange = { draft = draft + (field to it) },
                        enabled = !saving,
                        label = { Text(stringResource(label)) },
                        supportingText = { Text("${field.range.first}–${field.range.last}") },
                        isError = text.toIntOrNull()?.let { it in field.range } != true,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
                TextButton(enabled = !saving, onClick = {
                    draft = AgentLimit.entries.associateWith { it.default.toString() }
                }) { Text(stringResource(R.string.reset)) }
                if (failed) Text(stringResource(R.string.astra_limits_error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = valid && !saving, onClick = {
                val settings = draft.mapValues { it.value.toInt() }
                saving = true
                scope.launch {
                    try {
                        model.save(settings)
                        open = false
                    } catch (_: IOException) {
                        failed = true
                    } finally {
                        saving = false
                    }
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
        }
    )
}
