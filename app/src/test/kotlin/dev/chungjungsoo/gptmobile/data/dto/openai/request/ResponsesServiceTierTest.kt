package dev.chungjungsoo.gptmobile.data.dto.openai.request

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ResponsesServiceTierTest {
    private val json = Json { encodeDefaults = true }
    private val request = ResponsesRequest(model = "gpt-6.3-astra", input = emptyList())

    @Test
    fun defaultRequestOmitsServiceTier() {
        val body = json.encodeToJsonElement(ResponsesRequest.serializer(), request).jsonObject
        assertFalse("service_tier" in body)
    }

    @Test
    fun priorityIsIndependentOfReasoning() {
        val fast = request.copy(serviceTier = "priority")
        val body = json.encodeToJsonElement(ResponsesRequest.serializer(), fast).jsonObject
        assertEquals(JsonPrimitive("priority"), body["service_tier"])
        assertFalse("reasoning" in body)
    }
}
