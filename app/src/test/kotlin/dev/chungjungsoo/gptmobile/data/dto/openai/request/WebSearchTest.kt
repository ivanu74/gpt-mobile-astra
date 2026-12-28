package dev.chungjungsoo.gptmobile.data.dto.openai.request

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.datastore.WebSearchStore
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebSearchTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val profile = PlatformV2(
        name = "Astra",
        compatibleType = ClientType.OPENAI,
        apiUrl = ModelConstants.OPENAI_API_URL,
        model = ModelConstants.OPENAI_DEFAULT_MODEL
    )
    private val json = NetworkClient.openAIJson
    private val request = ResponsesRequest(model = profile.model, input = emptyList())

    @Test
    fun hostedSearchAndFunctionsShareOneToolsArray() {
        val function = ResponseFunctionTool("mcp_lookup", "Read", JsonObject(emptyMap()))
        val part = ResponseContentPart(type = "input_file", fileId = "file-1")
        val original = request.copy(
            input = listOf(ResponseInputMessage("user", ResponseInputContent.parts(listOf(part)))),
            reasoning = ReasoningConfig(effort = "high"),
            serviceTier = "priority",
            tools = listOf(function)
        )
        val result = original.withWebSearch(profile, true).withWebSearch(profile, true)
        val body = json.encodeToJsonElement(ResponsesRequest.serializer(), result).jsonObject
        assertEquals(
            json.parseToJsonElement("""[{"type":"function","name":"mcp_lookup","description":"Read","parameters":{}},{"type":"web_search"}]"""),
            body["tools"]
        )
        assertEquals(original, result.withWebSearch(profile, false))
    }

    @Test
    fun disabledOrMismatchedRequestsOmitTools() {
        val active = request.withWebSearch(profile, true)
        assertEquals(listOf(ResponseWebSearch), active.tools)
        assertFalse("tools" in json.encodeToJsonElement(ResponsesRequest.serializer(), request.withWebSearch(profile, false)).jsonObject)
        for (other in listOf(
            profile.copy(compatibleType = ClientType.CUSTOM),
            profile.copy(apiUrl = "https://api.openai.com.example.org/v1/"),
            profile.copy(model = "gpt-5.4"),
            profile.copy(uid = "")
        )) {
            assertEquals(request, active.withWebSearch(other, true))
        }
    }

    @Test
    fun searchIsOptInPerProfile() = runBlocking {
        val job = Job()
        try {
            val data = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(folder.root, "search.preferences_pb")
            }
            val store = WebSearchStore(data)
            assertFalse(store.enabled(profile).first())
            store.setEnabled(profile, true)
            assertTrue(WebSearchStore(data).enabled(profile).first())
            assertFalse(store.enabled(profile.copy(uid = "other")).first())
            store.setEnabled(profile, false)
            assertFalse(store.enabled(profile).first())
        } finally {
            job.cancelAndJoin()
        }
    }
}
