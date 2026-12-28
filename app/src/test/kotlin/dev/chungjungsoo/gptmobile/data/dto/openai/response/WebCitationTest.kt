package dev.chungjungsoo.gptmobile.data.dto.openai.response

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebCitationTest {
    private val citation = Json.parseToJsonElement(
        """{"type":"url_citation","url":"https://example.org/news","start_index":3,"end_index":8}"""
    )

    @Test
    fun deduplicatesOnlyIdenticalLocationsAndFallsBackToHost() {
        val later = Json.parseToJsonElement(
            """{"type":"url_citation","url":"https://example.org/news","title":"News","start_index":11,"end_index":14}"""
        )
        val results = parseWebCitations(listOf(later, citation, citation))
        assertEquals(listOf("example.org", "News"), results.map { it.title })
        assertEquals(listOf(3, 11), results.map { it.start })
    }

    @Test
    fun ignoresUnsafeUrlsAndBadRangesWithoutLosingValidLinks() {
        val invalid = listOf("javascript:alert(1)", "file:///tmp/f", "https://user@example.org", "//example.org").map {
            Json.parseToJsonElement(citation.toString().replace("https://example.org/news", it))
        }
        assertTrue(parseWebCitations(invalid).isEmpty())
        val reversed = Json.parseToJsonElement(citation.toString().replace(":8", ":1"))
        val unrelated = Json.parseToJsonElement("""{"type":"file_citation"}""")
        assertEquals(parseWebCitations(listOf(citation)), parseWebCitations(invalid + listOf(reversed, unrelated, citation)))
    }
}
