package dev.chungjungsoo.gptmobile.presentation.ui.chat

import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentDraftTest {
    private val pdf = ChatAttachment("document-123.pdf", "document-123.pdf", "Отчёт.pdf", "application/pdf", 42L)

    @Test
    fun newDraftOwnsItsCopyButHistoryDoesNot() {
        val draft = importedDraft(pdf)
        assertEquals(ChatAttachmentDraft.Status.Ready, draft.status)
        assertEquals("Отчёт.pdf", draft.displayName)
        assertTrue(draft.cleanupOnDiscard)
        assertFalse(ChatAttachmentDraft.fromAttachment(pdf).cleanupOnDiscard)
    }

    @Test
    fun mixedDraftReservesImageAndDocumentSizes() {
        val image = ChatAttachment("a.jpg", "b.jpg", "photo.jpg", "image/jpeg", 58L)
        val drafts = listOf(importedDraft(pdf), ChatAttachmentDraft.fromAttachment(image))
        assertEquals(AstraDocuments.MAX_BYTES - 100L, documentBudget(drafts))
        assertEquals(0L, documentBudget(drafts + ChatAttachmentDraft("pending.jpg")))
        assertEquals(0L, documentBudget(drafts + importedDraft(pdf.copy(sizeBytes = Long.MAX_VALUE))))
    }
}
