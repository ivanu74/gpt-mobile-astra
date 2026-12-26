package dev.chungjungsoo.gptmobile.presentation.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownSlicesTest {
    @Test
    fun longResponsesKeepHeadingsAndRespectBothLayoutLimits() {
        val parts = markdownSlices("## Title\n\n" + "**bold**\n\n".repeat(50) + "a".repeat(5000))
        assertTrue(parts.first().startsWith("## Title"))
        assertTrue(parts.all { fitsDirectTextField(it) })
        assertEquals(5000, parts.sumOf { part -> part.count { it == 'a' } })
    }

    @Test
    fun unfinishedFencesStayCodeAcrossPages() {
        val parts = markdownSlices("```kotlin\n" + "println(1)\n".repeat(100))
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.startsWith("```kotlin\n") && it.endsWith("\n```") && fitsDirectTextField(it) })
        assertEquals(100, parts.sumOf { part -> part.count { it == '1' } })
    }

    @Test
    fun longLineKeepsSurrogatePairs() {
        val text = "a".repeat(3997) + "🚀".repeat(4000)
        val parts = markdownSlices(text)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.none { it.last().isHighSurrogate() })
    }
}
