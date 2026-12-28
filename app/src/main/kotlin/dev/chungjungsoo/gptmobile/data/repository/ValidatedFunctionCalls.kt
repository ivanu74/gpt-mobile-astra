package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDeltaEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemAddedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseFailedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// One collection spans a single round, including any transport reconnects.
// Keep text live, but never expose a partial batch of calls to the agent.
internal fun Flow<ResponsesStreamEvent>.validatedFunctionCalls(allowed: Set<String>): Flow<ResponsesStreamEvent> = flow {
    val calls = sortedMapOf<Int, CallSlot>()
    val positions = mutableMapOf<String, Int>()
    var terminal = false

    fun slot(index: Int, id: String): CallSlot {
        check(index >= 0 && id.isNotBlank()) { "Invalid function item identity." }
        check(positions.getOrPut(id) { index } == index) { "Function item changed position." }
        val call = calls.getOrPut(index) { CallSlot(id) }
        check(call.id == id) { "Conflicting function item IDs." }
        return call
    }

    collect { event ->
        if (terminal) return@collect
        when (event) {
            is OutputItemAddedEvent -> if (event.item.type == "function_call") {
                slot(event.outputIndex, event.item.id).identify(event.item)
            } else {
                emit(event)
            }

            is FunctionCallArgumentsDeltaEvent -> {
                // Deltas may be replayed. Only a full snapshot can authorize a call.
                slot(event.outputIndex, event.itemId)
            }

            is FunctionCallArgumentsDoneEvent -> slot(event.outputIndex, event.itemId).finish(event.arguments)

            is OutputItemDoneEvent -> if (event.item.type == "function_call") {
                val call = slot(event.outputIndex, event.item.id)
                call.identify(event.item)
                event.item.arguments?.let(call::finish)
            } else {
                emit(event)
            }

            is ResponseCompletedEvent -> {
                terminal = true
                val response = event.response
                check(response.status == null || response.status == "completed") { "Response did not complete." }
                response.output?.let { items ->
                    val expected = items.withIndex().filter { it.value.type == "function_call" }
                    check(expected.size == calls.size && expected.all { (index, item) ->
                        item.id != null && calls[index]?.id == item.id && (item.status == null || item.status == "completed")
                    }) { "Function items do not match the completed response." }
                }
                val ids = mutableSetOf<String>()
                val ready = calls.map { (index, call) ->
                    val item = call.snapshot()
                    check(item.name in allowed && ids.add(checkNotNull(item.callId))) { "Unexpected or duplicate function call." }
                    index to item
                }
                for ((index, item) in ready) {
                    emit(OutputItemAddedEvent(index, item.copy(arguments = "")))
                    emit(FunctionCallArgumentsDoneEvent(item.id, index, checkNotNull(item.arguments)))
                }
                emit(event)
            }

            is ResponseErrorEvent, is ResponseFailedEvent -> {
                terminal = true
                emit(event)
            }

            else -> emit(event)
        }
    }
    if (!terminal) emit(ResponseErrorEvent(message = "OpenAI stream ended before completion. No tools started for this round."))
}

private class CallSlot(val id: String) {
    private var name: String? = null
    private var callId: String? = null
    private var arguments: JsonObject? = null

    fun identify(item: OutputItem) {
        item.name?.let {
            check(it.isNotBlank() && (name == null || name == it)) { "Conflicting function names." }
            name = it
        }
        item.callId?.let {
            check(it.isNotBlank() && (callId == null || callId == it)) { "Conflicting function call IDs." }
            callId = it
        }
    }

    fun finish(raw: String) {
        val parsed = try {
            Json.parseToJsonElement(raw) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        check(parsed != null) { "Invalid function arguments." }
        check(arguments == null || arguments == parsed) { "Conflicting function arguments." }
        arguments = parsed
    }

    fun snapshot(): OutputItem {
        check(name != null && callId != null && arguments != null) { "Incomplete OpenAI function call." }
        return OutputItem("function_call", id, callId, name, arguments.toString())
    }
}
