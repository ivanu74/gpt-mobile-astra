package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.agent.AgentToolExchange
import dev.chungjungsoo.gptmobile.data.agent.ProviderEvent
import dev.chungjungsoo.gptmobile.data.agent.ToolResultContent
import dev.chungjungsoo.gptmobile.data.agent.tool.ResolvedAgentTool
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEventStatus
import kotlinx.coroutines.CancellationException

private fun ToolResultContent.textValue(): String = when (this) {
    is ToolResultContent.Text -> text
    is ToolResultContent.Json -> value.toString()
    is ToolResultContent.ResourceLinks -> links.joinToString("\n") { it.uri }
}

internal fun AgentToolExchange.resultCost(): Long = results.sumOf { result ->
    8L + TokenEstimator.estimateText(result.callId) + TokenEstimator.estimateText(result.content.textValue())
}

internal fun AgentToolExchange.exchangeCost(): Long = resultCost() + calls.sumOf {
    16L + TokenEstimator.estimateText(it.callId) + TokenEstimator.estimateText(it.name) + TokenEstimator.estimateText(it.arguments.toString())
}

// One instance per run. The recovery source is never fed back to the provider as live exchanges.
internal class LiveCompaction(
    private val engine: CompactionEngine,
    initial: PreparedContext,
    tools: List<ResolvedAgentTool> = emptyList(),
    private val history: () -> List<ConversationTurn>
) {
    private val toolsByName = tools.associateBy { it.modelToolName }
    private val completed = mutableListOf<Round>()
    private var covered = 0
    private var progressOffset = 0
    private var active = initial
    private var pendingCost = 0L
    private val current = initial.turns.lastOrNull()?.takeIf { it.isCurrentTurn }
    private val ledger = initial.turns.filter { it.isToolHistory }
    private var prefix = initial.turns.filterNot { it.isToolHistory || it.isCurrentTurn }
    var usage: ProviderEvent.Usage? = null
    val hasExchanges: Boolean get() = completed.isNotEmpty()
    val compacted: Boolean get() = covered > 0

    suspend fun afterExchange(
        exchanges: List<AgentToolExchange>,
        progress: StringBuilder,
        platform: PlatformV2,
        state: suspend (Boolean) -> Unit,
        reopen: suspend (PreparedContext) -> Unit
    ): List<AgentToolExchange> {
        val newest = exchanges.last()
        completed += project(newest)
        pendingCost += newest.exchangeCost()
        val budget = active.tokenBudget
        val estimate = budget.estimatedInputTokens + pendingCost + TokenEstimator.estimateText(progress.substring(progressOffset))
        // Provider output already includes assistant text and generated function arguments.
        val calibrated = usage?.let { it.inputTokens.toLong() + it.outputTokens + newest.resultCost() } ?: 0L
        usage = null
        if (maxOf(estimate, calibrated) + budget.outputReserve < budget.contextLimit) return exchanges
        val diagnostic = CompactDiagnostic(CompactMode.MID_RUN, budget.contextLimit)
        return engine.observe(diagnostic, state) {
            try {
                check(exchanges.size == completed.size - covered)
                // Keep attachments available once, on a synthetic turn that cannot overwrite a saved message.
                val continuation = ConversationTurn(
                    checkpointUserMessage("Continue only the unfinished part of the reply. Do not repeat completed actions; verify uncertain outcomes first.", emptyList())
                        .copy(attachments = checkNotNull(current).userMessage.attachments),
                    null,
                    true
                )
                val fixed = budget.instructionTokens.toLong() + budget.toolDefinitionTokens + TokenEstimator.estimateTurn(continuation)
                val room = budget.contextLimit - fixed - budget.outputReserve - safetyMargin(budget.contextLimit) - TokenEstimator.estimateTurns(ledger)
                // Keep the latest unconsumed observation intact when possible. Never split a parallel round.
                val keep = if (exchanges.size > 1 && newest.exchangeCost() <= room / 3) 1 else 0
                val boundary = completed.size - keep
                val retained = exchanges.takeLast(keep)
                val retainedCost = retained.sumOf { it.exchangeCost() }
                val rows = completed.take(boundary).flatMap { it.records }
                val receipts = ledger + listOfNotNull(renderRecords(rows, ((room - retainedCost) / 3).tokenCount()))
                val receiptCost = TokenEstimator.estimateTurns(receipts)
                val available = budget.contextLimit - fixed - budget.outputReserve - safetyMargin(budget.contextLimit) - retainedCost - receiptCost
                // A fresh read that cannot be retained must reach the summarizer once. A later
                // rebuild uses only its reference, never historical file bodies or write arguments.
                val fresh = if (keep == 0) freshObservations(newest) else emptyList()
                val increment = exchangeTurns(covered, boundary, progress.substring(progressOffset)) + fresh
                val result = engine.compact(platform, prefix + increment, active.nativeItemsJson, available, diagnostic) {
                    history() + exchangeTurns(0, boundary, progress.toString()) + fresh
                }
                val nextPrefix = result.asTurns()
                val input = fixed + TokenEstimator.estimateTurns(nextPrefix) + TokenEstimator.estimateText(result.nativeItemsJson) + receiptCost
                val remaining = budget.contextLimit - budget.outputReserve - input
                if (remaining <= retainedCost || input + retainedCost >= maxOf(estimate, calibrated)) {
                    throw SummaryFailure(CompactProblem.CONTEXT_OVERFLOW)
                }
                val next = active.copy(
                    turns = nextPrefix + receipts + continuation,
                    toolEvidence = emptyList(),
                    nativeItemsJson = result.nativeItemsJson,
                    summaryText = result.summaryText,
                    representation = result.representation,
                    tokenBudget = budget.copy(estimatedInputTokens = input.toInt(), toolEvidenceTokens = receiptCost, remaining = remaining.toInt())
                )
                reopen(next)
                active = next
                prefix = nextPrefix
                covered = boundary
                pendingCost = retainedCost
                progressOffset = progress.length
                retained
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                throw (failure as? SummaryFailure ?: SummaryFailure(CompactProblem.SUMMARY_FAILED))
            }
        }
    }

    private data class Round(val records: List<ToolRecord>, val local: List<ToolEvidence>)

    private fun isExternal(name: String) = name.startsWith("mcp__") || name == "read_url" || name == "web_search"

    private fun project(exchange: AgentToolExchange): Round {
        check(exchange.calls.isNotEmpty() && exchange.calls.size == exchange.results.size)
        val records = mutableListOf<ToolRecord>()
        val local = mutableListOf<ToolEvidence>()
        exchange.calls.zip(exchange.results).forEach { (call, result) ->
            check(call.callId == result.callId)
            val value = result.content.textValue()
            if (isExternal(call.name)) {
                val resolved = toolsByName[call.name]
                records += toolRecords(
                    resolved?.realToolName ?: call.name.substringAfterLast("__"),
                    resolved?.connectionUid ?: call.name.takeIf { it.startsWith("mcp__") },
                    call.callId,
                    call.arguments,
                    value,
                    if (result.isError) ToolEventStatus.FAILED else ToolEventStatus.COMPLETED,
                    result.isError
                )
            } else {
                local += ToolEvidence("", call.name, "Arguments: ${call.arguments}\nOutcome: $value", result.isError)
                val state = if (result.isError) "failed or unconfirmed" else "completed"
                records += ToolRecord("${call.name.take(64)} ${call.callId.take(64)} $state", null, result.isError)
            }
        }
        return Round(records, local)
    }

    private fun freshObservations(exchange: AgentToolExchange): List<ConversationTurn> = exchange.calls.zip(exchange.results).mapNotNull { (call, result) ->
        if (!isExternal(call.name) || result.isError) return@mapNotNull null
        val tool = toolsByName[call.name]?.realToolName ?: call.name.substringAfterLast("__")
        if (tool in WRITE_TOOLS) return@mapNotNull null
        val item = ToolEvidence("", call.name, result.content.textValue(), false)
        ConversationTurn(checkpointUserMessage("Latest observation; extract relevant facts only.", listOf(item)), null, false)
    }

    private fun exchangeTurns(start: Int, end: Int, progress: String): List<ConversationTurn> = buildList {
        // The first checkpoint (or a full rebuild after native fallback) needs the task as history.
        // Later increments already have it in the previous window. Never append it as a fresh command.
        if (start == 0) {
            val task = checkNotNull(current).userMessage.content.ifBlank { "See the attached files." }
            add(summaryTurn("User request already in progress. Preserve its goal, constraints and unfinished steps:\n$task"))
        }
        if (progress.isNotBlank()) add(summaryTurn("Assistant progress: $progress"))
        for (index in start until end) {
            val items = completed[index].local
            if (items.isNotEmpty()) add(ConversationTurn(checkpointUserMessage("Round ${index + 1}", items), null, false))
        }
        if (start > 0 && isEmpty()) add(summaryTurn("Further tool outcomes are provided separately. Preserve the outstanding task."))
    }

    private companion object {
        val WRITE_TOOLS = setOf("push_files", "create_or_update_file", "create_pull_request", "update_pull_request", "create_branch", "delete_file")
    }
}
