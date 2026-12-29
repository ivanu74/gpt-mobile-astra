package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun summaryTurn(summary: String) = ConversationTurn(checkpointUserMessage(summary, emptyList()), null, false)

internal fun CompactOutput.asTurns(): List<ConversationTurn> = listOfNotNull(summaryText?.let(::summaryTurn))

internal fun validWindow(representation: CompactionRepresentation, raw: String?): Boolean {
    if (raw == null) return false
    val items = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return false
    if (items.isEmpty() || items.any { it !is JsonObject }) return false
    if (representation != CompactionRepresentation.NATIVE_OPENAI) return true
    return items.filterIsInstance<JsonObject>().any { item ->
        val encrypted = item["encrypted_content"] as? JsonPrimitive
        item["type"] == JsonPrimitive("compaction") && encrypted?.isString == true && encrypted.content.isNotBlank()
    }
}

internal class CompactionEngine(
    private val text: TextContextCompactor,
    private val nativeCompactors: List<ContextCompactor>
) {
    internal var reporter: suspend (CompactDiagnostic) -> Unit = {}

    suspend fun <T> observe(
        diagnostic: CompactDiagnostic,
        state: (suspend (Boolean) -> Unit)?,
        action: suspend () -> T
    ): T {
        // A collector failure must never become a provider retry or another emit on the same flow.
        state?.invoke(true)
        val result = try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            diagnostic.problem = diagnostic.problem ?: (failure as? SummaryFailure)?.problem ?: CompactProblem.SUMMARY_FAILED
            report(diagnostic)
            state?.invoke(false)
            throw failure
        }
        report(diagnostic)
        state?.invoke(false)
        return result
    }

    private suspend fun report(diagnostic: CompactDiagnostic) {
        if (diagnostic.line() == null) return
        try {
            reporter(diagnostic)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A diagnostic must not change the outcome of compaction.
        }
    }

    // The caller reserves the entire retained tail and final request overhead before entering.
    suspend fun compact(
        platform: PlatformV2,
        source: List<ConversationTurn>,
        nativeJson: String?,
        available: Long,
        diagnostic: CompactDiagnostic,
        fullSource: () -> List<ConversationTurn>
    ): CompactOutput {
        if (available <= 0) throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
        val limit = diagnostic.limit
        val target = minOf(limit / 4, MAX_SUMMARY_TOKENS, outputReserveTokens(platform), available.tokenCount()).coerceAtLeast(1)
        val sourceCost = TokenEstimator.estimateTurns(source).toLong() + TokenEstimator.estimateText(nativeJson)
        val native = nativeCompactors.firstOrNull { it.supports(platform, sourceCost.tokenCount()) }
        if (native != null) {
            val overhead = TokenEstimator.estimateText(platform.systemPrompt) + 64L + if (native is AnthropicNativeCompactor) outputReserveTokens(platform) else 0
            if (sourceCost + overhead <= limit) {
                // Ktor already retries transient transport failures. Do not resubmit permanent failures.
                try {
                    val output = native.compact(CompactInput(platform, platform.systemPrompt, source, emptyList(), nativeJson, target))
                    val size = TokenEstimator.estimateText(output.nativeItemsJson)
                    diagnostic.native = when {
                        !validWindow(output.representation, output.nativeItemsJson) -> NativeState.INVALID
                        size > available || size >= sourceCost -> NativeState.NO_SPACE
                        else -> NativeState.SUCCESS
                    }
                    if (diagnostic.native == NativeState.SUCCESS) return output
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: InvalidNativeWindow) {
                    diagnostic.native = NativeState.INVALID
                } catch (_: Exception) {
                    diagnostic.native = NativeState.FAILED
                }
            } else {
                diagnostic.native = NativeState.TOO_LARGE
            }
        }
        // Opaque windows are never interpreted as summary text or silently omitted on fallback.
        val transcript = if (nativeJson == null) source else fullSource()
        val overhead = TokenEstimator.estimateText(TextContextCompactor.SUMMARIZATION_PROMPT) + 96
        val batchLimit = limit - target - overhead
        if (batchLimit < 64 || transcript.isEmpty()) throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
        val summaryLimit = batchLimit / 2
        val chunks = transcript.flatMap { splitTurn(it, batchLimit - summaryLimit) }
        var index = 0
        var rolling: ConversationTurn? = null
        var output: CompactOutput? = null
        while (index < chunks.size) {
            currentCoroutineContext().ensureActive()
            val batch = mutableListOf<ConversationTurn>()
            rolling?.let { batch.add(it) }
            var used = TokenEstimator.estimateTurns(batch).toLong()
            val start = index
            while (index < chunks.size) {
                val cost = TokenEstimator.estimateTurn(chunks[index])
                if (used + cost > batchLimit) break
                batch.add(chunks[index++])
                used += cost
            }
            if (start == index) throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
            val final = index == chunks.size
            val room = if (final) minOf(available, summaryLimit.toLong()) else summaryLimit.toLong()
            val hardLimit = (room - TokenEstimator.estimateTurn(summaryTurn("")) - 1).tokenCount()
            if (hardLimit == 0) throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
            val cap = minOf(target, hardLimit)
            output = summarize(platform, batch, cap, hardLimit, diagnostic)
            rolling = summaryTurn(checkNotNull(output.summaryText))
        }
        return checkNotNull(output).copy(coveredTurnCount = transcript.size)
    }

    private suspend fun summarize(
        platform: PlatformV2,
        turns: List<ConversationTurn>,
        cap: Int,
        hardLimit: Int,
        diagnostic: CompactDiagnostic
    ): CompactOutput {
        var target = cap
        repeat(CompactionCoordinator.MAX_TEXT_ATTEMPTS) { attempt ->
            currentCoroutineContext().ensureActive()
            diagnostic.attempt = attempt + 1
            diagnostic.target = target
            diagnostic.estimated = 0
            diagnostic.output = null
            val input = CompactInput(platform, platform.systemPrompt, turns, emptyList(), null, target)
            try {
                // Leave bounded headroom for estimation error, never beyond the next batch or final window.
                return text.generateBounded(input, minOf(hardLimit, cap * 2), attempt > 0)
            } catch (error: SummaryFailure) {
                diagnostic.estimated = error.estimate
                diagnostic.output = error.reported
                if (attempt + 1 >= CompactionCoordinator.MAX_TEXT_ATTEMPTS) throw error
                // A truncated answer needs room to finish. Tighten only the prompt in that case.
                if (error.problem == CompactProblem.SUMMARY_OVER_BUDGET) target = maxOf(1, target * 2 / 3)
            }
        }
        throw SummaryFailure(CompactProblem.SUMMARY_FAILED)
    }

    private fun splitTurn(turn: ConversationTurn, limit: Int): List<ConversationTurn> {
        if (TokenEstimator.estimateTurn(turn) <= limit) return listOf(turn)
        val attachments = turn.userMessage.attachments + turn.assistantMessage?.attachments.orEmpty()
        val attachmentTurn = ConversationTurn(
            turn.userMessage.copy(id = 0, content = "Attachment from preceding conversation", attachments = attachments),
            null,
            false
        )
        if (attachments.isNotEmpty() && TokenEstimator.estimateTurn(attachmentTurn) > limit) {
            throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
        }
        val content = buildString {
            append("User: ")
            append(turn.userMessage.content)
            turn.assistantMessage?.content?.takeIf { it.isNotBlank() }?.let { append("\nAssistant: $it") }
        }
        val chunks = mutableListOf<ConversationTurn>()
        var start = 0
        while (start < content.length) {
            var low = start + 1
            var high = minOf(content.length.toLong(), start + (limit - 16) * 4L).toInt()
            var end = start
            while (low <= high) {
                val mid = low + (high - low) / 2
                if (TokenEstimator.estimateText(content.substring(start, mid)) <= limit - 16) {
                    end = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            if (end in 1 until content.length && content[end - 1].isHighSurrogate() && content[end].isLowSurrogate()) end--
            if (end <= start) throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
            chunks += ConversationTurn(MessageV2(content = content.substring(start, end), platformType = null), null, false)
            start = end
        }
        if (attachments.isNotEmpty()) chunks += attachmentTurn
        return chunks
    }

    private companion object {
        const val MAX_SUMMARY_TOKENS = 4096
    }
}
