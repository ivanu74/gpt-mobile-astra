package dev.chungjungsoo.gptmobile.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PersistAgentTurnRequest
import dev.chungjungsoo.gptmobile.data.database.entity.PersistAgentTurnResult
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.AstraFastModeStore
import dev.chungjungsoo.gptmobile.data.datastore.VerbosityStore
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ReasoningConfig
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseFunctionCallOutput
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponseTextConfig
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplyVerbosityTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val profile = PlatformV2(
        name = "Astra",
        compatibleType = ClientType.OPENAI,
        model = "gpt-6.3-astra",
        apiUrl = ModelConstants.OPENAI_API_URL
    )
    private val request = ResponsesRequest(profile.model, emptyList())

    @Test
    fun defaultsOmitTextAndExplicitLevelsOnlyChangeText() {
        val json = Json { encodeDefaults = true }
        val original = json.encodeToJsonElement(ResponsesRequest.serializer(), request).jsonObject
        assertFalse("text" in original)
        assertEquals(listOf("low", "medium", "high"), ReplyVerbosity.entries.map { it.wire })
        for (level in ReplyVerbosity.entries) {
            val explicit = request.copy(text = ResponseTextConfig(level.wire))
            val body = json.encodeToJsonElement(ResponsesRequest.serializer(), explicit).jsonObject
            assertEquals(original, body - "text")
            assertEquals(level.wire, body.getValue("text").jsonObject.getValue("verbosity").jsonPrimitive.content)
        }
        assertNull(ReplyVerbosity.parse("max"))
    }

    @Test
    fun eligibilityDoesNotDependOnThinking() {
        assertTrue(ReplyVerbosity.supports(profile.copy(reasoning = false)))
        assertTrue(ReplyVerbosity.supports(profile.copy(reasoning = true)))
        assertFalse(ReplyVerbosity.supports(profile.copy(model = "other")))
        assertFalse(ReplyVerbosity.supports(profile.copy(apiUrl = "https://example.invalid/v1/")))
        assertFalse(ReplyVerbosity.supports(profile.copy(uid = "")))
        assertFalse(ReplyVerbosity.supports(profile.copy(compatibleType = ClientType.ANTHROPIC)))
    }

    @Test
    fun chatOverridesAreIsolatedAndResetToEachProfile() = withStore { store, _ ->
        assertNull(store.snapshot(profile.uid, 1))
        store.saveProfile(profile.uid, ReplyVerbosity.HIGH)
        store.saveChat(1, ReplyVerbosity.LOW)
        assertEquals(ReplyVerbosity.LOW, store.snapshot(profile.uid, 1))
        assertEquals(ReplyVerbosity.LOW, store.snapshot("second", 1))
        assertEquals(ReplyVerbosity.HIGH, store.snapshot(profile.uid, 2))
        assertNull(store.snapshot("second", 2))
        store.saveChat(1, null)
        assertEquals(ReplyVerbosity.HIGH, store.snapshot(profile.uid, 1))
        assertNull(store.snapshot("second", 1))
        store.saveProfile(profile.uid, null)
        assertNull(store.snapshot(profile.uid, 1))
    }

    @Test
    fun firstSendTransfersOnlyThisDraftAndSavedOverridesFollowCopies() = withStore { store, _ ->
        val room = ChatRoomV2(title = "", enabledPlatform = listOf(profile.uid))
        val other = ChatRoomV2(title = "", enabledPlatform = listOf(profile.uid))
        checkNotNull(room.draftVerbosity).value = ReplyVerbosity.MEDIUM
        assertNull(checkNotNull(other.draftVerbosity).value)
        val message = MessageV2(content = "hello", platformType = null)
        val backend = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ChatRepository::class.java)) { _, method, _ ->
            when (method.name) {
                "persistAgentTurn" -> PersistAgentTurnResult(room.copy(id = 7), message.copy(chatId = 7), emptyList(), emptyList())
                "duplicateChatV2" -> room.copy(id = 8)
                "deleteChatsV2" -> Unit
                else -> error(method.name)
            }
        } as ChatRepository
        val repository = AstraChatRepository(backend, verbosity = store)
        val saved = repository.persistAgentTurn(PersistAgentTurnRequest(room.copy(title = "test"), message, emptyList(), emptyMap()))
        assertEquals(ReplyVerbosity.MEDIUM, store.snapshot(profile.uid, saved.userMessage.chatId))
        assertNull(store.snapshot(profile.uid, 0))
        val copy = repository.duplicateChatV2(saved.chatRoom)
        repository.deleteChatsV2(listOf(saved.chatRoom))
        assertNull(store.chat(7).first())
        assertEquals(ReplyVerbosity.MEDIUM, store.chat(copy.id).first())
    }

    @Test
    fun toolRoundsShareOneSnapshotButSummaryAndUnrelatedRequestsDoNot() = withStore { store, fast ->
        val sent = mutableListOf<ResponsesRequest>()
        val transport = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(OpenAIAPI::class.java)) { _, method, args ->
            check(method.name == "streamResponses")
            sent.add(args[0] as ResponsesRequest)
            flowOf(ResponseCompletedEvent(ResponseObject("response", status = "completed")))
        } as OpenAIAPI
        val api = AstraChatApi(transport, fast)
        val config = ProviderRequestConfig(profile.apiUrl, profile.token)
        val followUp = request.copy(
            input = listOf(ResponseFunctionCallOutput("call_1", "ok")),
            previousResponseId = "resp_1",
            reasoning = ReasoningConfig("high", "auto")
        )
        val backend = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ChatRepository::class.java)) { _, method, _ ->
            check(method.name == "completeChat")
            flow<ApiState> {
                api.streamResponses(request, 30, config).collect()
                store.saveChat(7, ReplyVerbosity.HIGH)
                api.streamResponses(followUp, 30, config).collect()
                SummaryResponsesApi(api).streamResponses(request, 30, config).collect()
                api.streamResponses(request, 30, config.copy(apiUrl = "https://example.invalid/")).collect()
            }
        } as ChatRepository
        val repository = AstraChatRepository(backend, verbosity = store)
        val messages = listOf(MessageV2(chatId = 7, content = "hello", platformType = null))
        store.saveChat(7, ReplyVerbosity.LOW)
        repository.completeChat(messages, emptyList(), profile, "first").collect()
        assertEquals(request.copy(text = ResponseTextConfig("low")), sent[0])
        assertEquals(followUp.copy(text = ResponseTextConfig("low")), sent[1])
        assertEquals(request, sent[2])
        assertEquals(request, sent[3])
        api.streamResponses(request, 30, config).collect()
        assertEquals(request, sent[4])
        repository.completeChat(messages, emptyList(), profile, "next").collect()
        assertEquals(ResponseTextConfig("high"), sent[5].text)
    }

    private fun withStore(test: suspend (VerbosityStore, AstraFastModeStore) -> Unit) = runBlocking {
        val job = Job()
        try {
            val data = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "verbosity.preferences_pb")
            }
            test(VerbosityStore(data), AstraFastModeStore(data))
        } finally {
            job.cancelAndJoin()
        }
    }
}
