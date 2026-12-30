package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.presentation.theme.GPTMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatMarkdownTableInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun narrowTableWrapsHeaderAndBodyWithoutEllipsis() {
        val heading = "Потенциал применения в мобильных приложениях"
        val value = "Локальная обработка документов и исходного кода"
        render("|Направление|$heading|\n|---|---|\n|$value|🟢 Высокий|\n|Анализ|Да|")
        assertWrapped(heading)
        assertWrapped(value)
        compose.onNodeWithText("Анализ").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun wideTableScrollsToLastColumnAtLargeFontScale() {
        val value = "LongUnbrokenIdentifier".repeat(5)
        render("|A|B|C|D|\n|---|---|---|---|\n|First|Second|Third|$value|", fontScale = 1.5f)
        assertWrapped(value)
        compose.onNodeWithText(value).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("First").performScrollTo().assertIsDisplayed()
    }

    private fun render(markdown: String, fontScale: Float = 1f) {
        compose.setContent {
            val density = Density(LocalDensity.current.density, fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                GPTMobileTheme {
                    ChatMarkdown(
                        content = markdown,
                        modifier = Modifier.width(296.dp).verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }

    private fun assertWrapped(text: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertTrue(layout.lineCount > 1)
        assertFalse(layout.hasVisualOverflow)
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
        assertFalse((0 until layout.lineCount).any { layout.isLineEllipsized(it) })
    }
}
