package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.WebSearchStore
import dev.chungjungsoo.gptmobile.data.dto.openai.request.supportsWebSearch
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class WebSearchViewModel @Inject constructor(private val store: WebSearchStore) : ViewModel() {
    fun enabled(profile: PlatformV2) = store.enabled(profile)

    fun save(profile: PlatformV2, value: Boolean, onError: () -> Unit) {
        viewModelScope.launch {
            try {
                store.setEnabled(profile, value)
            } catch (_: IOException) {
                onError()
            }
        }
    }
}

@Composable
internal fun WebSearchControls(profiles: List<PlatformV2>, enabled: Boolean) {
    val eligible = profiles.filter(::supportsWebSearch)
    if (eligible.isEmpty()) return
    val viewModel = hiltViewModel<WebSearchViewModel>()
    val context = LocalContext.current.applicationContext
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        eligible.forEach { profile ->
            key(profile.uid) {
                val flow = remember(viewModel, profile.uid) { viewModel.enabled(profile) }
                val checked by flow.collectAsStateWithLifecycle(initialValue = null)
                var confirm by remember { mutableStateOf(false) }
                val save: (Boolean) -> Unit = { value ->
                    viewModel.save(profile, value) {
                        Toast.makeText(context, R.string.astra_search_failed, Toast.LENGTH_LONG).show()
                    }
                }
                val label = stringResource(R.string.astra_search_label, profile.name)
                FilterChip(
                    selected = checked == true,
                    enabled = enabled && checked != null,
                    onClick = { if (checked == true) save(false) else confirm = true },
                    label = { Text(label) },
                    leadingIcon = { Icon(if (checked == true) Icons.Outlined.Check else Icons.Outlined.Search, null) }
                )
                if (confirm) {
                    AlertDialog(
                        onDismissRequest = { confirm = false },
                        title = { Text(label) },
                        text = { Text(stringResource(R.string.astra_search_cost)) },
                        confirmButton = {
                            TextButton(enabled = enabled, onClick = {
                                confirm = false
                                save(true)
                            }) { Text(stringResource(R.string.confirm)) }
                        },
                        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } }
                    )
                }
            }
        }
    }
}
