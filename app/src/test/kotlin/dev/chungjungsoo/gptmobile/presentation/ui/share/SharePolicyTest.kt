package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.presentation.ui.chat.ChatAttachmentDraft
import dev.chungjungsoo.gptmobile.presentation.ui.chat.directDraftSeed
import dev.chungjungsoo.gptmobile.presentation.ui.chat.importedDraft
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharePolicyTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun mirroredTextAndUriAreIncludedOnce() {
        val text = "Пример 📝\nhttps://example.org"
        val payload = sharePayload(listOf(text, text), listOf("file", "file"))
        assertEquals(text, payload.text)
        assertEquals("file", payload.stream)
    }

    @Test(expected = MultipleSharedFiles::class)
    fun twoDifferentFilesRejectEvenTheCaption() {
        sharePayload(listOf("caption"), listOf(1, 1, 2))
    }

    @Test
    fun subjectAndLinkRemainPlainText() {
        val payload = sharePayload<String>(listOf("Subject", "https://example.org"), emptyList())
        assertEquals("Subject\nhttps://example.org", payload.text)
        assertNull(payload.stream)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyShareFails() {
        sharePayload<String>(listOf("   "), emptyList())
    }

    @Test
    fun exactTextLimitIsAccepted() {
        val text = "a".repeat(SHARE_TEXT_LIMIT)
        assertEquals(text, sharePayload<String>(listOf(text), emptyList()).text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun textLimitIncludesSeparators() {
        sharePayload(listOf("a".repeat(SHARE_TEXT_LIMIT - 1), "b"), listOf(1))
    }

    @Test
    fun rejectsOwnOrAmbiguousAuthority() {
        listOf(null, "", "APP", "app.fileprovider", "user@app", "app%2efileprovider").forEach {
            assertFalse(externalAuthority(it, "app"))
        }
        assertTrue(externalAuthority("other.provider", "app"))
    }

    @Test
    fun rejectsUnsafeNamesAndMismatchedTypes() {
        listOf("../a.pdf", "a\\b.pdf", "a\u202e.pdf", "a\n.pdf", "x".repeat(256) + ".pdf", "test.zip").forEach {
            assertTrue(runCatching { shareFormat(it, null) }.isFailure)
        }
        assertTrue(runCatching { shareFormat("x.kt", "image/jpeg") }.isFailure)
        assertTrue(runCatching { shareFormat("x.jpg", "image/png") }.isFailure)
    }

    @Test
    fun codeAndImageFallback() {
        assertEquals("text/plain", shareFormat("Source.KT", "application/octet-stream").mime)
        assertEquals("image.jpg", shareFormat(null, "image/jpeg").name)
        assertEquals("image/png", shareFormat("Image.png", "image/*").mime)
    }

    @Test
    fun signatureChecksRejectDisguisedData() {
        val file = folder.newFile()
        file.writeText("%PDF-1.7")
        verifyDocument(file, "pdf")
        file.writeBytes(byteArrayOf(0, 12, 1))
        for (ext in listOf("kt", "pdf", "doc", "docx")) {
            assertTrue(runCatching { verifyDocument(file, ext) }.isFailure)
        }
    }

    @Test
    fun officeContainerRequiresCorrectPart() {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            listOf("[Content_Types].xml", "word/document.xml").forEach {
                zip.putNextEntry(ZipEntry(it))
                zip.closeEntry()
            }
        }
        verifyDocument(file, "docx")
        assertTrue(runCatching { verifyDocument(file, "xlsx") }.isFailure)
    }

    @Test
    fun exactBudgetAllowsEofProbe() {
        val input = ShareBudget(3).limit("abc".byteInputStream()) {}
        assertEquals(97, input.read())
        assertEquals(2, input.read(ByteArray(32)))
        assertEquals(-1, input.read())
    }

    @Test
    fun excessByteExhaustsTheBudgetAndDeletesTheCopy() {
        val budget = ShareBudget(3)
        val source = "abcde".byteInputStream()
        val failure = runCatching { copySharedImage(folder.root, "png", budget.limit(source) {}) }.exceptionOrNull()
        assertTrue(failure is ShareTooLarge)
        assertEquals(1, source.available())
        assertTrue(folder.root.listFiles().isNullOrEmpty())
        assertTrue(runCatching { budget.limit(source) {}.read() }.exceptionOrNull() is ShareTooLarge)
        assertEquals(1, source.available())
    }

    @Test
    fun cancellationRemovesIncompleteImage() {
        var reads = 0
        val stream = ShareBudget().limit(ByteArray(32768).inputStream()) {
            if (++reads > 1) throw CancellationException()
        }
        assertTrue(runCatching { copySharedImage(folder.root, "jpg", stream) }.exceptionOrNull() is CancellationException)
        assertTrue(folder.root.listFiles().isNullOrEmpty())
    }

    @Test
    fun emptyFileLeavesNoCopy() {
        assertTrue(runCatching { copySharedImage(folder.root, "png", "".byteInputStream()) }.isFailure)
        assertTrue(folder.root.listFiles().isNullOrEmpty())
    }

    @Test
    fun cleanupKeepsSavedAndUnrelatedDirectories() {
        val saved = folder.newFolder(UUID.randomUUID().toString())
        val abandoned = folder.newFolder(UUID.randomUUID().toString())
        val unrelated = folder.newFolder("other")
        val file = File(saved, "saved.txt").apply { writeText("data") }
        sweepShares(folder.root, setOf(saved.name))
        assertTrue(file.exists())
        assertTrue(unrelated.exists())
        assertFalse(abandoned.exists())
    }

    @Test
    fun multipleSharesAppendToOneDraft() {
        val first = appendShare("question", "link")
        assertEquals("question\nlink", appendShare(first, ""))
        assertEquals("question\nlink\ncaption", appendShare("$first\n", "caption"))
        assertEquals("question", appendShare("", "question"))
    }

    @Test
    fun shortDraftSurvivesRecreationWithoutLayingOutHugeText() {
        assertEquals("existing draft", directDraftSeed("existing draft"))
        assertEquals("", directDraftSeed("a".repeat(SHARE_TEXT_LIMIT)))
        assertEquals("", directDraftSeed("\n".repeat(100)))
    }

    @Test
    fun combinedLimitIncludesOriginalAndPreparedSizes() {
        val file = folder.newFile().apply { writeText("abcd") }
        val image = ChatAttachment(file.path, file.path, "photo.png", "image/png", 2L)
        val draft = listOf(importedDraft(image))
        assertTrue(fitsDraft(draft, AstraDocuments.MAX_BYTES - 4))
        assertFalse(fitsDraft(draft, AstraDocuments.MAX_BYTES - 3))
        assertFalse(fitsDraft(listOf(importedDraft(image.copy(sizeBytes = 6))), AstraDocuments.MAX_BYTES - 5))
        assertFalse(fitsDraft(listOf(ChatAttachmentDraft(file.path)), 1L))
    }

    @Test
    fun recentChatsExcludeCurrentAndAreLimitedToTen() {
        val chats = (1..13).map { ChatRoomV2(it, "chat", listOf("a"), updatedAt = it.toLong()) }
        assertEquals((12 downTo 3).toList(), recentShares(chats, 13).map { it.id })
    }

    @Test
    fun documentsRequireEveryProfileToBeEnabledAndOfficial() {
        val official = PlatformV2(uid = "a", name = "a", enabled = true, compatibleType = ClientType.OPENAI, apiUrl = "https://api.openai.com/v1", model = "test")
        val profiles = listOf(official, official.copy(uid = "b", apiUrl = "https://example.org/v1"), official.copy(uid = "c", enabled = false))
        val eligible = shareProfiles(profiles, true)
        assertTrue(canShareTo(listOf("a"), eligible))
        assertFalse(canShareTo(listOf("a", "b"), eligible))
        assertFalse(canShareTo(listOf("c"), eligible))
        assertFalse(canShareTo(emptyList(), eligible))
        assertTrue(canShareTo(listOf("a", "b"), shareProfiles(profiles, false)))
    }
}
