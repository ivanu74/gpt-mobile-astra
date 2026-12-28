package dev.chungjungsoo.gptmobile.presentation.ui.chat

import dev.chungjungsoo.gptmobile.data.database.entity.AssistantTimelineItem
import dev.chungjungsoo.gptmobile.data.database.entity.AssistantTimelineListConverter
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.openai.response.WebCitation
import dev.chungjungsoo.gptmobile.util.collectApiStateUpdates
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSourcesTest {
    private val link = WebCitation("https://example.org/a(b)", "News", 0, 4)

    @Test
    fun searchProgressIsTransientAndSecondRoundLinksSurviveReopen() = runTest {
        val converter = AssistantTimelineListConverter()
        var history = emptyList<AssistantTimelineItem>()
        var sawSearch = false
        var raw = ""
        flowOf<ApiState>(
            ApiState.Success("Intro "),
            ApiState.ToolCall(0),
            ApiState.WebSearch(true, 0, emptyList()),
            ApiState.WebSearch(false, 0, emptyList()),
            ApiState.Success("news"),
            ApiState.WebSearch(false, 4, listOf(link)),
            ApiState.Done
        ).collectApiStateUpdates(onUpdate = { text, _, items ->
            raw = text
            sawSearch = sawSearch || items.any { it.searching }
            history = converter.fromString(converter.fromList(items))
            assertFalse(history.any { it.searching })
        })
        assertTrue(sawSearch)
        assertEquals("Intro news", raw)
        assertEquals(listOf(link.copy(start = 6, end = 10)), history.flatMap { it.citations })
        assertTrue(converter.fromString("""[{"type":"TEXT","content":"old"}]""").single().citations.isEmpty())
    }

    @Test
    fun repeatedSourcesShareNumbersAndUnsafeStoredLinksAreIgnored() {
        val links = formatAnswerLinks(
            "news news",
            listOf(link.copy(start = 5, end = 9), link, link, link.copy(url = "javascript:bad"), link.copy(end = 10))
        )
        assertEquals(listOf(link), links.sources)
        val marker = "[【1】](https://example.org/a%28b%29)"
        assertEquals("news $marker news $marker", links.markdown)
    }

    @Test
    fun interruptedSearchDoesNotLeaveAnActiveIndicator() = runTest {
        var latest = emptyList<AssistantTimelineItem>()
        flowOf<ApiState>(ApiState.WebSearch(true, 0, emptyList()), ApiState.Error("offline"))
            .collectApiStateUpdates(onUpdate = { _, _, items -> latest = items })
        assertTrue(latest.isEmpty())
    }
}
