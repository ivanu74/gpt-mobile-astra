package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.effectiveRunId
import dev.chungjungsoo.gptmobile.data.model.ClientType
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class CompactionCoordinator(
    private val store: CompactionStore,
    private val contextBuilder: ContextBuilder,
    private val capacityResolver: ModelCapacityResolver,
    textCompactor: TextContextCompactor,
    nativeCompactors: List<ContextCompactor>,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 }
) {
    internal val engine = CompactionEngine(textCompactor, nativeCompactors)
    private val usageBaselines = ConcurrentHashMap<Pair<Int, String>, UsageBaseline>()

    fun recordUsage(
        chatId: Int,
        platform: PlatformV2,
        turns: List<ConversationTurn>,
        evidence: List<ToolEvidence>,
        toolNames: List<String>,
        prepared: PreparedContext,
        totalTokens: Int
    ) {
        if (chatId == 0 || totalTokens <= 0) return
        usageBaselines[chatId to platform.uid] = UsageBaseline(
            turns.size,
            CompactionKeys.sourceFingerprint(turns, platform, evidence, toolNames),
            prepared.coveredTurnCount,
            prepared.sourcePrefixFingerprint,
            totalTokens,
            prepared.turns.firstOrNull { it.isToolHistory }?.userMessage?.content
        )
    }

    suspend fun prepare(
        chatId: Int,
        userMessages: List<MessageV2>,
        assistantMessages: List<List<MessageV2>>,
        platform: PlatformV2,
        toolEvidence: List<ToolEvidence> = emptyList(),
        toolDefinitionTokens: Int = 0,
        toolDefinitionNames: List<String> = emptyList(),
        force: Boolean = false,
        protectCurrent: Boolean = true,
        outputReserve: Int? = null,
        history: ToolHistory = ToolHistory(),
        onCompactionState: (suspend (Boolean) -> Unit)? = null
    ): CompactionOutcome {
        // Manual compaction has no active request, even if the final saved turn is unanswered.
        val messages = if (force || !protectCurrent) userMessages.map { it.withoutRecording() } else userMessages
        val eligible = contextBuilder.build(messages, assistantMessages, platform)
        val capacity = (capacityResolver.resolve(platform) as? ModelCapacityResolution.Known)?.capacity
            ?: return CompactionOutcome.NeedsCapacity(platform)
        val limit = contextLimit(platform, capacity) ?: return CompactionOutcome.NeedsCapacity(platform)
        val reserve = outputReserve ?: outputReserveTokens(platform)
        val instructions = TokenEstimator.estimateText(platform.systemPrompt)
        val fixed = instructions.toLong() + toolDefinitionTokens
        val room = limit - fixed - reserve
        val current = eligible.lastOrNull()?.takeIf { protectCurrent && it.assistantMessage == null }
        val currentCost = current?.let(TokenEstimator::estimateTurn) ?: 0
        if (currentCost > room) return CompactionOutcome.InputTooLarge(INPUT_TOO_LARGE)
        val endpointKey = CompactionKeys.endpointModelKey(platform)
        val existing = if (chatId != 0) store.getCheckpoint(chatId, platform.uid) else null
        fun fingerprint(turns: List<ConversationTurn>) = CompactionKeys.sourceFingerprint(
            turns,
            platform,
            evidenceForTurns(turns, toolEvidence),
            toolDefinitionNames
        )
        val previous = existing?.takeIf {
            it.endpointModelKey == endpointKey &&
                it.coveredTurnCount in 0..eligible.size &&
                it.sourcePrefixFingerprint == fingerprint(eligible.take(it.coveredTurnCount))
        }?.let(::decodeCheckpoint)
        val preserved = existing?.takeIf { previous != null }
        // The ledger is rebuilt from selected traces, not embedded in an opaque or lossy summary.
        // Budget the actual envelope once and do not invalidate a prefix when newer evidence arrives.
        val ledger = try {
            history.render(minOf(limit / 8, ((room - currentCost) / 3).tokenCount()))
        } catch (failure: SummaryFailure) {
            val diagnostic = CompactDiagnostic(if (force) CompactMode.MANUAL else CompactMode.AUTO, limit, problem = failure.problem)
            return engine.observe(diagnostic, onCompactionState) { CompactionOutcome.Failed(failure.problem.name, preserved) }
        }
        val ledgerCost = ledger?.let(TokenEstimator::estimateTurn) ?: 0
        val covered = preserved?.coveredTurnCount ?: 0
        val remaining = eligible.drop(covered)
        val uncovered = if (preserved == null) toolEvidence else evidenceForTurns(remaining, toolEvidence)
        val priorSummary = listOfNotNull(previous?.summaryText?.let(::summaryTurn))
        val restored = priorSummary + listOfNotNull(ledger) + attributedTurnsForCompaction(remaining, uncovered)
        val rawEstimate = fixed + TokenEstimator.estimateTurns(restored) + TokenEstimator.estimateText(previous?.nativeItemsJson)
        val baseline = usageBaselines[chatId to platform.uid]?.takeIf {
            it.turnCount <= eligible.size &&
                it.coveredTurnCount == covered &&
                it.ledger == ledger?.userMessage?.content &&
                (preserved == null || it.checkpointFingerprint == preserved.sourcePrefixFingerprint) &&
                it.sourceFingerprint == CompactionKeys.sourceFingerprint(eligible.take(it.turnCount), platform, toolEvidence, toolDefinitionNames)
        }
        val estimated = maxOf(
            rawEstimate,
            baseline?.let { it.totalTokens.toLong() + TokenEstimator.estimateTurns(eligible.drop(it.turnCount)) } ?: 0L
        )
        fun budget(cost: Long, evidence: List<ToolEvidence>) = TokenBudget(
            contextLimit = limit,
            estimatedInputTokens = cost.tokenCount(),
            outputReserve = reserve,
            instructionTokens = instructions,
            toolDefinitionTokens = toolDefinitionTokens,
            toolEvidenceTokens = (ledgerCost.toLong() + TokenEstimator.estimateEvidence(evidence)).tokenCount(),
            remaining = (limit - cost - reserve).coerceAtLeast(Int.MIN_VALUE.toLong()).toInt()
        )
        fun ready() = CompactionOutcome.Ready(
            PreparedContext(
                instructions = platform.systemPrompt,
                turns = restored,
                toolEvidence = uncovered,
                nativeItemsJson = previous?.nativeItemsJson,
                summaryText = previous?.summaryText,
                representation = previous?.representation ?: CompactionRepresentation.RAW,
                tokenBudget = budget(estimated, uncovered),
                coveredTurnCount = covered,
                sourcePrefixFingerprint = preserved?.sourcePrefixFingerprint ?: fingerprint(emptyList())
            )
        )
        val over = estimated + reserve >= limit
        if (!force && !over) return ready()
        val tailSize = if (protectCurrent) retainedCount(remaining, uncovered, maxOf((room - ledgerCost) / 4, currentCost.toLong()), current != null) else 0
        val prefix = remaining.dropLast(tailSize)
        if (prefix.isEmpty() && !over) return ready()
        val tail = remaining.takeLast(tailSize)
        val tailEvidence = evidenceForTurns(tail, uncovered)
        val retained = listOfNotNull(ledger) + attributedTurnsForCompaction(tail, tailEvidence)
        val prefixEvidence = evidenceForTurns(prefix, uncovered)
        val source = priorSummary + attributedTurnsForCompaction(prefix, prefixEvidence)
        val coveredTurns = eligible.take(covered + prefix.size)
        val diagnostic = CompactDiagnostic(if (force) CompactMode.MANUAL else CompactMode.AUTO, limit)
        return engine.observe(diagnostic, onCompactionState) {
            try {
                val retainedCost = TokenEstimator.estimateTurns(retained)
                val available = room - retainedCost - safetyMargin(limit)
                val output = engine.compact(platform, source, previous?.nativeItemsJson, available, diagnostic) {
                    attributedTurnsForCompaction(coveredTurns, evidenceForTurns(coveredTurns, toolEvidence))
                }
                val workingTurns = output.asTurns() + retained
                val cost = fixed + TokenEstimator.estimateTurns(workingTurns) + TokenEstimator.estimateText(output.nativeItemsJson)
                if (cost + reserve > limit || (over && cost >= estimated)) throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
                val fingerprint = fingerprint(coveredTurns)
                val working = SerializedWorkingContext(
                    representation = output.representation,
                    instructions = platform.systemPrompt,
                    summaryText = output.summaryText,
                    nativeItemsJson = output.nativeItemsJson,
                    estimatedTokens = cost.toInt()
                )
                val checkpoint = ContextCheckpoint(
                    chatId = chatId,
                    platformUid = platform.uid,
                    sourcePrefixFingerprint = fingerprint,
                    endpointModelKey = endpointKey,
                    coveredTurnCount = coveredTurns.size,
                    representation = output.representation,
                    serializedWorkingContext = json.encodeToString(working),
                    estimatedTokens = cost.toInt(),
                    updatedAt = nowSeconds()
                )
                if (chatId != 0) {
                    currentCoroutineContext().ensureActive()
                    try {
                        store.saveCheckpoint(checkpoint)
                        usageBaselines.remove(chatId to platform.uid)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        throw SummaryFailure(CompactProblem.CHECKPOINT_FAILED)
                    }
                }
                CompactionOutcome.Compacted(
                    PreparedContext(
                        instructions = platform.systemPrompt,
                        turns = workingTurns,
                        toolEvidence = tailEvidence,
                        nativeItemsJson = output.nativeItemsJson,
                        summaryText = output.summaryText,
                        representation = output.representation,
                        tokenBudget = budget(cost, tailEvidence),
                        coveredTurnCount = coveredTurns.size,
                        sourcePrefixFingerprint = fingerprint
                    ),
                    checkpoint
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val problem = (failure as? SummaryFailure)?.problem ?: CompactProblem.SUMMARY_FAILED
                diagnostic.problem = problem
                CompactionOutcome.Failed(problem.name, preserved)
            }
        }
    }

    suspend fun validateDraft(
        platform: PlatformV2,
        message: MessageV2,
        toolDefinitionTokens: Int = 0,
        outputReserve: Int? = null
    ): CompactionOutcome? {
        val resolution = capacityResolver.resolveForDraft(platform) ?: return null
        val capacity = (resolution as? ModelCapacityResolution.Known)?.capacity ?: return CompactionOutcome.NeedsCapacity(platform)
        val limit = contextLimit(platform, capacity) ?: return CompactionOutcome.NeedsCapacity(platform)
        val reserve = outputReserve ?: outputReserveTokens(platform)
        val instructions = TokenEstimator.estimateText(platform.systemPrompt)
        val draft = TokenEstimator.estimateTurn(ConversationTurn(message, null, true))
        if (draft.toLong() + instructions + toolDefinitionTokens + reserve > limit) {
            return CompactionOutcome.InputTooLarge(INPUT_TOO_LARGE)
        }
        return null
    }

    private fun decodeCheckpoint(checkpoint: ContextCheckpoint): SerializedWorkingContext? = runCatching {
        val working = json.decodeFromString(SerializedWorkingContext.serializer(), checkpoint.serializedWorkingContext)
        require(working.representation == checkpoint.representation)
        when (working.representation) {
            CompactionRepresentation.TEXT_SUMMARY -> require(!working.summaryText.isNullOrBlank() && working.nativeItemsJson == null)

            CompactionRepresentation.NATIVE_OPENAI, CompactionRepresentation.NATIVE_ANTHROPIC -> {
                require(working.summaryText == null && validWindow(working.representation, working.nativeItemsJson))
            }

            CompactionRepresentation.RAW -> error("Raw history is not a compaction checkpoint")
        }
        working
    }.getOrNull()

    private fun evidenceForTurns(turns: List<ConversationTurn>, evidence: List<ToolEvidence>): List<ToolEvidence> {
        if (evidence.isEmpty()) return emptyList()
        val coveredRunIds = turns.mapNotNull { it.assistantMessage?.effectiveRunId() }.toSet()
        return evidence.filter { it.runId in coveredRunIds }
    }

    private fun retainedCount(turns: List<ConversationTurn>, evidence: List<ToolEvidence>, budget: Long, protectLast: Boolean): Int {
        val byRun = evidence.groupBy { it.runId }
        var used = 0L
        var count = 0
        for (turn in turns.asReversed()) {
            if (count == turns.lastIndex && !(count == 0 && protectLast)) break
            val items = byRun[turn.assistantMessage?.effectiveRunId()].orEmpty()
            // Charge the rendered envelope, status labels and all associated outcomes before retaining a turn.
            val cost = TokenEstimator.estimateTurn(turn).toLong() + TokenEstimator.estimateTurns(attributedTurnsForCompaction(emptyList(), items))
            if (used + cost > budget && !(count == 0 && protectLast)) break
            count++
            used += cost
        }
        return count
    }

    private fun contextLimit(platform: PlatformV2, capacity: ModelCapacity): Int? {
        capacity.effectiveContextWindowTokens?.let { return it }
        return if (platform.compatibleType == ClientType.LITERT_LM) platform.maxTokens?.takeIf { it > 0 } else null
    }

    private data class UsageBaseline(
        val turnCount: Int,
        val sourceFingerprint: String,
        val coveredTurnCount: Int,
        val checkpointFingerprint: String,
        val totalTokens: Int,
        val ledger: String?
    )

    companion object {
        const val MAX_NATIVE_ATTEMPTS = 1
        const val MAX_TEXT_ATTEMPTS = 2
        private const val INPUT_TOO_LARGE = "The current message cannot fit in this model's context window. Original draft was kept."
        private val json = Json { ignoreUnknownKeys = true }
    }
}

internal fun safetyMargin(limit: Int): Int = (limit / 100).coerceIn(1, 512)
