package dev.chungjungsoo.gptmobile.data.network

import com.sun.net.httpserver.HttpServer
import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.provider.documentPart
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.AstraAudio
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.AstraChatProfile
import dev.chungjungsoo.gptmobile.data.repository.AttachmentUploadCoordinator
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioUploadTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val network = NetworkClient(CIO)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:${server.address.port}/v1/"
    private val profile = PlatformV2(uid = "test", name = "OpenAI", compatibleType = ClientType.OPENAI, apiUrl = ModelConstants.OPENAI_API_URL, model = "gpt-6.3-astra")
    private val calls = CopyOnWriteArrayList<String>()
    private val uploads = CopyOnWriteArrayList<String>()
    private val api = OpenAIAPIImpl(network)
    private val loopback = object : OpenAIAPI by api {
        override suspend fun uploadFile(filePath: String, fileName: String, mimeType: String, config: ProviderRequestConfig) =
            api.uploadFile(filePath, fileName, mimeType, config.copy(apiUrl = base))

        override suspend fun isFileAvailable(fileId: String, config: ProviderRequestConfig) =
            api.isFileAvailable(fileId, config.copy(apiUrl = base))
    }
    private val coordinator = AttachmentUploadCoordinator(loopback, AnthropicAPIImpl(network), GoogleAPIImpl(network))

    @Volatile
    private var lookupStatus = 200

    @Before
    fun start() {
        server.createContext("/v1/files") { request ->
            calls += "${request.requestMethod} ${request.requestURI.path}"
            val post = request.requestMethod == "POST"
            if (post) uploads += request.requestBody.use { it.readBytes().toString(Charsets.ISO_8859_1) }
            val body = """{"id":"file-${uploads.size}"}""".toByteArray()
            request.sendResponseHeaders(if (post) 200 else lookupStatus, body.size.toLong())
            request.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @After
    fun stop() {
        server.stop(0)
        network().close()
    }

    private fun message(): MessageV2 {
        val frame = byteArrayOf(-1, -5, 0x14, 0).copyOf(96)
        val audio = AstraAudio.importFile(folder.root, "lesson.mp3", "audio/mpeg", (frame + frame).inputStream(), 192)
        return MessageV2(content = "Explain", platformType = null, attachments = listOf(audio))
    }

    @Test
    fun reopeningDuringOneRunReusesTheUploadAndExpiryAppliesOnlyToAudio() = runBlocking {
        val original = message()
        withContext(AstraChatProfile(profile)) {
            val first = coordinator.ensureMessageAttachmentsForPlatform(original, profile)
            val continued = coordinator.ensureMessageAttachmentsForPlatform(original.copy(content = "Continue"), profile)
            assertEquals(first.attachments, continued.attachments)
            assertEquals("file-1", continued.attachments.single().documentPart(profile.uid).fileId)
        }
        assertEquals(listOf("POST /v1/files"), calls)
        val body = uploads.single()
        for (field in listOf("purpose", "user_data", "expires_after[anchor]", "created_at", "expires_after[seconds]", "86400", "lesson.mp3", "audio/mpeg")) {
            assertTrue(field, field in body)
        }
        val doc = folder.newFile("note.txt").apply { writeText("note") }
        api.uploadFile(doc.path, doc.name, "text/plain", ProviderRequestConfig(base, null))
        assertEquals(2, uploads.size)
        assertFalse("expires_after" in uploads.last())
    }

    @Test
    fun reuseOnSuccessStopOnUncertainLookupAndReplaceOnlyOnNotFound() = runBlocking {
        val saved = coordinator.ensureMessageAttachmentsForPlatform(message(), profile)
        assertEquals(saved, coordinator.ensureMessageAttachmentsForPlatform(saved, profile))
        lookupStatus = 503
        val failure = runCatching { coordinator.ensureMessageAttachmentsForPlatform(saved, profile) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(1, uploads.size)
        lookupStatus = 404
        val replaced = coordinator.ensureMessageAttachmentsForPlatform(saved, profile)
        assertEquals("file-2", replaced.attachments.single().documentPart(profile.uid).fileId)
        assertEquals(listOf("POST /v1/files") + List(3) { "GET /v1/files/file-1" } + "POST /v1/files", calls)
    }
}
