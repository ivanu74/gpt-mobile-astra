package dev.chungjungsoo.gptmobile.presentation.ui.setting

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.datastore.VerbosityStore
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import dev.chungjungsoo.gptmobile.presentation.common.RadioItem
import dev.chungjungsoo.gptmobile.presentation.common.SettingItem
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class VerbosityViewModel @Inject constructor(internal val store: VerbosityStore) : ViewModel() {
    internal fun save(onFailure: () -> Unit, write: suspend VerbosityStore.() -> Unit) {
        viewModelScope.launch {
            try {
                store.write()
            } catch (_: IOException) {
                onFailure()
            }
        }
    }
}

@Composable
internal fun verbosityLabel(value: ReplyVerbosity?): String = stringResource(
    when (value) {
        ReplyVerbosity.LOW -> R.string.astra_verbosity_low
        ReplyVerbosity.MEDIUM -> R.string.astra_verbosity_medium
        ReplyVerbosity.HIGH -> R.string.astra_verbosity_high
        null -> R.string.astra_verbosity_default
    }
)

@Composable
internal fun VerbosityDialog(
    selected: ReplyVerbosity?,
    resetLabel: String,
    onDismiss: () -> Unit,
    onSelect: (ReplyVerbosity?) -> Unit
) {
    AlertDialog(
        title = { Text(stringResource(R.string.astra_verbosity)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(stringResource(R.string.astra_verbosity_hint))
                RadioItem(title = resetLabel, description = null, value = "", selected = selected == null) { onSelect(null) }
                ReplyVerbosity.entries.forEach { level ->
                    RadioItem(title = verbosityLabel(level), description = null, value = level.wire, selected = selected == level) {
                        onSelect(level)
                    }
                }
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun ProfileVerbositySetting(uid: String) {
    val model = hiltViewModel<VerbosityViewModel>()
    val context = LocalContext.current.applicationContext
    val selected by remember(model, uid) { model.store.profile(uid) }.collectAsStateWithLifecycle(initialValue = null)
    var open by remember(uid) { mutableStateOf(false) }
    SettingItem(
        title = stringResource(R.string.astra_verbosity),
        description = verbosityLabel(selected),
        onItemClick = { open = true },
        showTrailingIcon = true,
        showLeadingIcon = false
    )
    if (open) {
        VerbosityDialog(selected, verbosityLabel(null), { open = false }) { value ->
            open = false
            model.save({ Toast.makeText(context, R.string.astra_save_failed, Toast.LENGTH_LONG).show() }) {
                saveProfile(uid, value)
            }
        }
    }
}
