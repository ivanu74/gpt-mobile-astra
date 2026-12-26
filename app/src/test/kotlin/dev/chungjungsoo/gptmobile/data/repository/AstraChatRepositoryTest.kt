package dev.chungjungsoo.gptmobile.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.AstraFastModeStore
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AstraChatRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun priorityFollowsTheCollectingProfileEvenWithIdenticalCredentials() = runBlocking {
        val job = Job()
        try {
            val data = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "test.preferences_pb")
            }
            val store = AstraFastModeStore(data)
            val profile = PlatformV2(
                name = "Astra",
                compatibleType = ClientType.OPENAI,
                model = "gpt-6.3-astra",
                apiUrl = ModelConstants.OPENAI_API_URL
            )
            val tiers = mutableListOf<String?>()
            val transport = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(OpenAIAPI::class.java)) { _, method, args ->
                check(method.name == "streamResponses")
                tiers.add((args[0] as ResponsesRequest).serviceTier)
                emptyFlow<ResponsesStreamEvent>()
            } as OpenAIAPI
            val api = AstraChatApi(transport, store)
            val request = ResponsesRequest(model = profile.model, input = emptyList())
            val config = ProviderRequestConfig(profile.apiUrl, profile.token)
            val backend = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ChatRepository::class.java)) { _, method, _ ->
                check(method.name == "completeChat")
                flow<ApiState> { api.streamResponses(request, 30, config).collect() }
            } as ChatRepository
            val repository = AstraChatRepository(backend)
            val chat = repository.completeChat(emptyList(), emptyList(), profile, "a")
            chat.collect()
            store.setEnabled(profile, true)
            chat.collect()
            repository.completeChat(emptyList(), emptyList(), profile.copy(uid = "other"), "b").collect()
            api.streamResponses(request, 30, config).collect()
            store.setEnabled(profile, false)
            chat.collect()
            assertEquals(listOf(null, "priority", null, null, null), tiers)
        } finally {
            job.cancelAndJoin()
        }
    }
}
