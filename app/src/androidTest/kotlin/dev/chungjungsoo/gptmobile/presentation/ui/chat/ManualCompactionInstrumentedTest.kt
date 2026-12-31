package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import dev.chungjungsoo.gptmobile.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ManualCompactionInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun progressDisablesActionsDuringSettingsSaveAndOnReentry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val compact = context.getString(R.string.chat_compact_now)
        val progress = context.getString(R.string.chat_context_compacting)
        val save = context.getString(R.string.save)
        val saving = mutableStateOf(false)
        val active = mutableStateOf(false)
        val open = mutableStateOf(true)
        var requests = 0
        compose.setContent {
            CompositionLocalProvider(LocalManualCompaction provides active.value) {
                if (open.value) {
                    ChatContextDialog(
                        platformName = "Profile",
                        model = "Test",
                        contextWindowTokens = null,
                        detectedContextWindowTokens = 8192,
                        resumableReplies = false,
                        supportsResumableReplies = false,
                        canCompact = !saving.value,
                        onConfirm = { _, _, now ->
                            if (now) requests++
                            saving.value = true
                        },
                        onDismiss = { open.value = false }
                    )
                }
            }
        }
        compose.onNodeWithText(compact).performClick()
        compose.onNodeWithText(progress).assertIsNotEnabled()
        compose.onNodeWithText(save).assertIsNotEnabled()
        compose.runOnIdle {
            open.value = false
            saving.value = false
            active.value = true
        }
        compose.waitForIdle()
        compose.runOnIdle { open.value = true }
        compose.onNodeWithText(progress).assertIsNotEnabled()
        compose.runOnIdle { active.value = false }
        compose.onNodeWithText(compact).assertIsEnabled()
        compose.onNodeWithText(save).assertIsEnabled()
        compose.runOnIdle { assertEquals(1, requests) }
    }
}
