package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionBatchTest {
    @Test
    fun oversizedUnicodeTurnKeepsItsAttachmentExactlyOnce() = runBlocking {
        val image = ChatAttachment("/tmp/image", "", "image.png", "image/png", 20)
        val content = "Длинное сообщение 😀".repeat(1600)
        val original = MessageV2(id = 7, content = content, platformType = null, attachments = listOf(image))
        val source = listOf(ConversationTurn(original, null, false))
        val platform = PlatformV2(uid = "test", name = "OpenAI", compatibleType = ClientType.OPENAI, apiUrl = "https://example.invalid", model = "test", maxTokens = 128)
        val seen = mutableListOf<MessageV2>()
        val compactor = TextContextCompactor { _, _, turns ->
            seen += turns.dropLast(1).map { it.userMessage }
            "short summary"
        }
        val engine = CompactionEngine(compactor, emptyList())
        engine.compact(platform, source, null, 8000L, CompactDiagnostic(CompactMode.AUTO, 8192)) { source }
        assertEquals(listOf(image), seen.flatMap { it.attachments })
        assertTrue(seen.all { it.id == 0 })
        val chunks = seen.filter { it.attachments.isEmpty() && !it.content.startsWith("Conversation checkpoint:") }
        assertTrue(chunks.size > 1)
        assertTrue(chunks.none { it.content.last().isHighSurrogate() })
        assertEquals("User: $content", chunks.joinToString("") { it.content })
    }
}
