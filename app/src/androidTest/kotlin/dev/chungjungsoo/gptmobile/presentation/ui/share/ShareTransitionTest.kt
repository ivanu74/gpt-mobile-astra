package dev.chungjungsoo.gptmobile.presentation.ui.share

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import dev.chungjungsoo.gptmobile.presentation.theme.GPTMobileTheme
import dev.chungjungsoo.gptmobile.presentation.ui.chat.ChatInputBox
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShareTransitionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun nextScreenNeverInheritsResumedDuringTransition() {
        val source = MutableStateFlow(Lifecycle.State.RESUMED)
        val target = MutableStateFlow(Lifecycle.State.STARTED)
        val current = mutableStateOf(source)
        val frames = mutableListOf<Boolean>()
        compose.setContent {
            val entry = current.value
            val ready = shareScreenReady(entry)
            SideEffect { if (entry === target) frames.add(ready) }
        }
        compose.runOnIdle { current.value = target }
        compose.runOnIdle {
            assertTrue(frames.isNotEmpty())
            assertFalse(frames.any { it })
            target.value = Lifecycle.State.RESUMED
        }
        compose.runOnIdle { assertEquals(true, frames.last()) }
    }

    @Test
    fun recreatingComposerPreservesDraftAndAppendsOnlyOnce() {
        val draft = TextFieldState("question")
        val generation = mutableStateOf(0)
        compose.setContent {
            GPTMobileTheme {
                key(generation.value) { ChatInputBox(inputState = draft) }
            }
        }
        compose.runOnIdle {
            assertEquals("question", draft.text.toString())
            draft.setTextAndPlaceCursorAtEnd(appendShare(draft.text.toString(), "caption"))
        }
        compose.onNodeWithText("question\ncaption").assertExists()
        compose.runOnIdle { generation.value++ }
        compose.onNodeWithText("question\ncaption").assertExists()
        compose.runOnIdle { assertEquals("question\ncaption", draft.text.toString()) }
    }
}
