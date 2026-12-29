package dev.chungjungsoo.gptmobile.presentation.ui.setting

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import dev.chungjungsoo.gptmobile.BuildConfig
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.presentation.theme.GPTMobileTheme
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AboutScreenInstrumentedTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun englishDescriptionsAreSharedAcrossLocales() {
        fun localized(language: String) = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        )
        val english = localized("en")
        val russian = localized("ru")
        for (id in listOf(R.string.astra_about_description, R.string.astra_about_summary)) {
            assertEquals(english.getString(id), russian.getString(id))
        }
        assertTrue(russian.getString(R.string.astra_about_description).startsWith("Compare answers"))
        assertEquals("Установка и обновление", russian.getString(R.string.astra_about_install))
    }

    @Test
    fun displaysBuildAndOnlyOpensRequestedProjectLinks() {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) {
                opened.add(uri)
            }
        }
        var libraries = false
        rule.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                GPTMobileTheme {
                    AboutScreen(onNavigationClick = {}, onNavigationToLicense = { libraries = true })
                }
            }
        }
        rule.onNodeWithText("GPT Mobile Astra").assertExists()
        rule.onNodeWithText(context.getString(R.string.astra_about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)).assertExists()
        rule.onNodeWithText(context.getString(R.string.astra_about_description)).assertExists()
        // Back, copy version, three project links and the local library list.
        assertEquals(6, rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        assertTrue(opened.isEmpty())
        for (id in listOf(R.string.astra_about_source, R.string.astra_about_install, R.string.astra_about_license, R.string.astra_about_libraries)) {
            rule.onNodeWithText(context.getString(id)).performScrollTo().performClick()
        }
        rule.runOnIdle {
            assertTrue(libraries)
            assertEquals(listOf(AstraProject.REPOSITORY, AstraProject.INSTALL, AstraProject.LICENSE), opened)
        }
    }
}
