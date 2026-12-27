package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.agent.provider.documentPart
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseContentPart
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AstraDocumentsTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun recognizesDocumentsByFinalExtension() {
        assertEquals("application/pdf", AstraDocuments.mimeType("Brief.PDF"))
        for (extension in listOf("docx", "xlsx", "pptx")) {
            assertTrue(AstraDocuments.mimeType("sample.$extension")!!.startsWith("application/vnd.openxmlformats-"))
        }
        assertNull(AstraDocuments.mimeType("brief.pdf.exe"))
        assertEquals("Main.kt.txt", AstraDocuments.uploadName("Main.kt"))
    }

    @Test
    fun boundsActualBytesAndRemovesIncompleteCopies() {
        for (data in listOf("", "12345")) {
            assertThrows(IllegalArgumentException::class.java) {
                AstraDocuments.importFile(directory.root, "notes.txt", data.byteInputStream(), 4)
            }
        }
        assertTrue(directory.root.listFiles()!!.isEmpty())
        val file = AstraDocuments.importFile(directory.root, "../notes.txt", "1234".byteInputStream(), 4)
        assertEquals(4L, file.sizeBytes)
        assertEquals(directory.root.listFiles()!!.single().absolutePath, file.localFilePath)
    }

    @Test
    fun encodesOnlyTheCurrentProfilesFileId() {
        val document = ChatAttachment("private", "private", "notes.pdf", "application/pdf", 12)
        val ref = AttachmentProviderRef("a", AttachmentRemoteType.OPENAI_FILE, "file-123", mimeType = document.mimeType, uploadedAt = 0)
        val uploaded = document.upsertProviderRef(ref)
        val json = Json { encodeDefaults = true }
        assertEquals(
            json.parseToJsonElement("""{"type":"input_file","file_id":"file-123"}"""),
            json.encodeToJsonElement(ResponseContentPart.serializer(), uploaded.documentPart("a"))
        )
        assertThrows(IllegalStateException::class.java) { uploaded.documentPart("b") }
        assertThrows(IllegalStateException::class.java) {
            document.upsertProviderRef(ref.copy(remoteType = AttachmentRemoteType.GOOGLE_FILE)).documentPart("a")
        }
    }
}
