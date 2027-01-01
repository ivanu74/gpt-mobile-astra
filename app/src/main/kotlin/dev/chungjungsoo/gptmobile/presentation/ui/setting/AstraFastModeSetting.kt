package dev.chungjungsoo.gptmobile.presentation.ui.setting

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.AstraFastModeStore
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import dev.chungjungsoo.gptmobile.data.model.supportsAstraFastMode
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class AstraFastModeViewModel @Inject constructor(private val store: AstraFastModeStore) : ViewModel() {
    fun enabled(platform: PlatformV2) = store.enabled(platform)

    fun update(platform: PlatformV2, value: Boolean, onFailure: () -> Unit) {
        viewModelScope.launch {
            try {
                store.setEnabled(platform, value)
            } catch (_: IOException) {
                onFailure()
            }
        }
    }
}

@Composable
internal fun AstraFastModeSetting(platform: PlatformV2) {
    if (ReplyVerbosity.supports(platform)) ProfileVerbositySetting(platform.uid)
    if (!supportsAstraFastMode(platform) || platform.uid.isBlank()) return
    val viewModel = hiltViewModel<AstraFastModeViewModel>()
    val context = LocalContext.current.applicationContext
    val enabled = remember(viewModel, platform.uid) { viewModel.enabled(platform) }
    val checked by enabled.collectAsStateWithLifecycle(initialValue = null)
    AstraFastModeSwitch(
        platform = platform,
        checked = checked ?: return,
        onCheckedChange = { value ->
            viewModel.update(platform, value) {
                android.widget.Toast.makeText(context, R.string.astra_save_failed, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    )
}
