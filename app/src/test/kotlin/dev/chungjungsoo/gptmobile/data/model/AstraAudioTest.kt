package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.provider.documentPart
import dev.chungjungsoo.gptmobile.data.database.entity.ChatAttachmentListConverter
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AstraAudioTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val profile = PlatformV2(name = "OpenAI", compatibleType = ClientType.OPENAI, model = "gpt-6.3-astra", apiUrl = ModelConstants.OPENAI_API_URL)
    private val audio = ChatAttachment("path", "path", "lesson.mp3", "audio/mpeg", 800, durationMs = 50)

    // Synthetic MPEG-1 Layer III frames at 48 kHz: 1,152 samples or 24 ms each.
    private val frame = byteArrayOf(-1, -5, 0x14, 0).copyOf(96)
    private val tag = byteArrayOf(73, 68, 51, 4, 0, 0, 0, 0, 0, 2, 1, 2)

    private fun read(bytes: ByteArray, mime: String? = "audio/mpeg", remaining: Long = AstraDocuments.MAX_BYTES) =
        AstraAudio.importFile(folder.root, "lesson.MP3", mime, bytes.inputStream(), remaining)

    @Test
    fun variableBitrateCountsFramesNotTagsOrSize() {
        val faster = byteArrayOf(-1, -5, -108, 0).copyOf(384)
        val bytes = tag + frame + faster + frame + "TAG".toByteArray().copyOf(128)
        val file = read(bytes, "application/octet-stream")
        assertEquals(72L, checkNotNull(file.durationMs))
        assertEquals("audio/mpeg", file.mimeType)
        assertEquals(bytes.size.toLong(), file.sizeBytes)
        assertArrayEquals(bytes, File(file.localFilePath).readBytes())
        assertTrue(AstraDocuments.isDocument(file))
        assertNull(AstraDocuments.mimeType(file.displayName))
    }

    @Test
    fun rejectsInvalidHeadersTruncationAndMimeWithoutLeavingCopies() {
        for (bytes in listOf(byteArrayOf(), tag, "%PDF-1.4".toByteArray(), frame, frame + frame.copyOf(95), frame + ByteArray(96))) {
            assertThrows(IllegalArgumentException::class.java) { read(bytes) }
        }
        assertThrows(IllegalArgumentException::class.java) { read(frame + frame, "audio/wav") }
        assertThrows(AstraAudio.TooLarge::class.java) { read(frame + frame, remaining = 191) }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test
    fun enforcesDurationIndependentlyOfCompressedSize() {
        val fiveMinutes = ByteArray(frame.size * 12_500) { frame[it % frame.size] }
        assertThrows(AstraAudio.TooLong::class.java) { read(fiveMinutes + fiveMinutes.copyOf(11 * frame.size)) }
        assertTrue(folder.root.listFiles()!!.isEmpty())
        assertEquals(300_000L, checkNotNull(read(fiveMinutes, null).durationMs))
    }

    @Test
    fun requiresOfficialProfileAndOneBoundedRecording() {
        AstraDocuments.validateRequest(listOf(audio), profile)
        for (other in listOf(profile.copy(model = "gpt-6.2-astra"), profile.copy(apiUrl = "https://api.openai.com.example.org/v1"), profile.copy(compatibleType = ClientType.GOOGLE))) {
            assertThrows(IllegalStateException::class.java) { AstraDocuments.validateRequest(listOf(audio), other) }
        }
        val image = ChatAttachment("x", "x", "x.jpg", "image/jpeg", AstraDocuments.MAX_BYTES - audio.sizeBytes)
        AstraDocuments.validateRequest(listOf(image, audio), profile)
        assertThrows(IllegalStateException::class.java) { AstraDocuments.validateRequest(listOf(image.copy(sizeBytes = image.sizeBytes + 1), audio), profile) }
        assertThrows(IllegalStateException::class.java) { AstraDocuments.validateRequest(listOf(audio, audio), profile) }
        for (bad in listOf(audio.copy(durationMs = null), audio.copy(durationMs = 301_000), audio.copy(sizeBytes = 15L * 1024 * 1024 + 1))) {
            assertThrows(IllegalStateException::class.java) { AstraDocuments.validateRequest(listOf(bad), profile) }
        }
    }

    @Test
    fun roomReadsLegacyAttachmentsAndRoundTripsAudio() {
        val converter = ChatAttachmentListConverter()
        val legacy = converter.fromString("""[{"localFilePath":"a","preparedFilePath":"a","displayName":"a.pdf","mimeType":"application/pdf","sizeBytes":12}]""").single()
        assertNull(legacy.durationMs)
        val files = listOf(legacy, audio)
        assertEquals(files, converter.fromString(converter.fromList(files)))
    }

    @Test
    fun encodesOnlyTheMatchingProfilesAudioFileId() {
        val ref = AttachmentProviderRef(profile.uid, AttachmentRemoteType.OPENAI_FILE, "file-1", mimeType = audio.mimeType, uploadedAt = 1)
        val saved = audio.upsertProviderRef(ref)
        assertThrows(IllegalStateException::class.java) { saved.documentPart("other") }
        val encoded = NetworkClient.openAIJson.encodeToString(saved.documentPart(profile.uid))
        assertEquals(Json.parseToJsonElement("""{"type":"input_audio","file_id":"file-1"}"""), Json.parseToJsonElement(encoded))
    }
}
