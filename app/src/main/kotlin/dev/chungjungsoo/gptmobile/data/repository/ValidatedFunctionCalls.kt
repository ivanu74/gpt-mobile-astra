package dev.chungjungsoo.gptmobile.data.repository

import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDeltaEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemAddedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseBillingItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseFailedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// One collection spans a single round, including any transport reconnects.
// Keep text live, but never expose a partial batch of calls to the agent.
internal fun Flow<ResponsesStreamEvent>.validatedFunctionCalls(
    allowed: Set<String>,
    failureMessage: suspend (FunctionCallFailure) -> String = { it.message.orEmpty() }
): Flow<ResponsesStreamEvent> = flow {
    val calls = sortedMapOf<Int, CallSlot>()
    val positions = mutableMapOf<String, Int>()
    var terminal = false

    fun slot(index: Int, id: String): CallSlot {
        validate(index >= 0 && id.isNotBlank(), "identity", index)
        validate(positions.getOrPut(id) { index } == index, "position", index)
        val call = calls.getOrPut(index) { CallSlot(id, index) }
        validate(call.id == id, "item_id", index)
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

            is FunctionCallArgumentsDoneEvent -> slot(event.outputIndex, event.itemId).finish(
                event.arguments,
                Snapshot("arguments.done", event.sequence, event.resumeAttempt, event.arguments)
            )

            is OutputItemDoneEvent -> if (event.item.type == "function_call") {
                val call = slot(event.outputIndex, event.item.id)
                validate(event.item.status == null || event.item.status == "completed", "item_status", event.outputIndex)
                call.identify(event.item)
                event.item.arguments?.let {
                    call.finish(it, Snapshot("item.done", event.sequence, event.resumeAttempt, it))
                }
            } else {
                emit(event)
            }

            is ResponseCompletedEvent -> {
                terminal = true
                val response = event.response
                validate(response.error == null && (response.status == null || response.status == "completed"), "status")
                val expected = response.output?.withIndex()?.filter { it.value.type == "function_call" }
                if (expected != null) {
                    validate(expected.size == calls.size, "item_count")
                    for ((index, item) in expected) {
                        val call = calls[index] ?: throw FunctionCallFailure("position index=$index")
                        call.verifyCompleted(item, event)
                    }
                }
                val ids = mutableSetOf<String>()
                val ready = calls.map { (index, call) ->
                    val item = call.snapshot()
                    validate(item.name in allowed && ids.add(checkNotNull(item.callId)), "unexpected_or_duplicate", index)
                    index to item
                }
                for ((index, item) in ready) {
                    emit(OutputItemAddedEvent(index, item.copy(arguments = "")))
                    emit(FunctionCallArgumentsDoneEvent(item.id, index, checkNotNull(item.arguments)))
                }
                // The usage ledger needs only type, id and status, not another copy of file contents.
                val billing = response.output?.map { ResponseBillingItem(it.type, it.id, it.status) }
                emit(event.copy(response = response.copy(output = billing)))
            }

            is ResponseErrorEvent, is ResponseFailedEvent -> {
                terminal = true
                emit(event)
            }

            else -> emit(event)
        }
    }
    validate(terminal, "interrupted")
}.catch { error ->
    if (error !is FunctionCallFailure) throw error
    emit(ResponseErrorEvent(code = error.code, message = failureMessage(error)))
}

// Diagnostics are constructed from local labels and numeric metadata only.
internal class FunctionCallFailure(val diagnostic: String, val conflict: Boolean = false) : IllegalStateException(
    if (conflict) "Conflicting function arguments. No tools started for this round." else "Could not validate function calls. No tools started for this round."
) {
    val code = if (conflict) "function_arguments_conflict" else "function_validation"
}

private fun validate(valid: Boolean, reason: String, index: Int? = null) {
    if (!valid) throw FunctionCallFailure("$reason index=$index")
}

// Count the argument JSON as received, not the whole SSE envelope. Do not retain the raw string.
private class Snapshot(private val source: String, private val sequence: Int?, private val attempt: Int, raw: String) {
    private val chars = raw.length
    private val replacements = raw.count { it == '\uFFFD' }
    private val bytes = raw.encodeToByteArray().size

    override fun toString(): String = "$source sequence=$sequence attempt=$attempt chars=$chars bytes=$bytes U+FFFD=$replacements"
}

private class CallSlot(val id: String, private val index: Int) {
    private var name: String? = null
    private var callId: String? = null
    private var arguments: JsonObject? = null
    private var first: Snapshot? = null

    fun identify(item: OutputItem) {
        item.name?.let {
            validate(it.isNotBlank() && (name == null || name == it), "name", index)
            name = it
        }
        item.callId?.let {
            validate(it.isNotBlank() && (callId == null || callId == it), "call_id", index)
            callId = it
        }
    }

    fun finish(raw: String, source: Snapshot) {
        val parsed = try {
            Json.parseToJsonElement(raw) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw FunctionCallFailure("invalid_arguments index=$index source=$source")
        val prior = arguments
        if (prior == null) {
            arguments = parsed
            first = source
        } else if (prior != parsed) {
            val difference = if (prior.keys == parsed.keys) "values" else "keys"
            throw FunctionCallFailure("conflict=$difference index=$index first=$first next=$source", conflict = true)
        }
    }

    fun verifyCompleted(item: ResponseBillingItem, event: ResponseCompletedEvent) {
        validate(item.id == id && (item.status == null || item.status == "completed"), "completed_item", index)
        validate(item.name == null || item.name == name, "completed_name", index)
        validate(item.callId == null || item.callId == callId, "completed_call_id", index)
        // A completed response can corroborate a snapshot, never supply a missing one.
        item.arguments?.let {
            validate(arguments != null, "missing_snapshot", index)
            finish(it, Snapshot("response.completed", event.sequence, event.resumeAttempt, it))
        }
    }

    fun snapshot(): OutputItem {
        validate(name != null && callId != null && arguments != null, "incomplete", index)
        return OutputItem("function_call", id, callId, name, arguments.toString())
    }
}
