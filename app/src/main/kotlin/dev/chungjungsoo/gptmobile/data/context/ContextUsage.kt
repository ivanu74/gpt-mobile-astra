package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.tool.CurrentDateTool
import dev.chungjungsoo.gptmobile.data.agent.tool.ReadUrlTool
import dev.chungjungsoo.gptmobile.data.agent.tool.namespaceMcpToolName
import dev.chungjungsoo.gptmobile.data.database.dao.AgentToolBindingWithConnection
import dev.chungjungsoo.gptmobile.data.database.entity.BuiltInAgentTool
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolConnectionType
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEvent
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import kotlinx.serialization.json.Json

internal data class ContextUsage(
    val uid: String,
    val input: Int,
    val reserve: Int,
    val window: Int?,
    val protectedInput: Int
) {
    val remaining: Int? get() = window?.let { (it.toLong() - input - reserve).tokenCount() }
    val fraction: Float get() = window?.let { (input.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    val tooLarge: Boolean get() = window != null && protectedInput.toLong() + reserve > window
    val needsCompaction: Boolean get() = !tooLarge && remaining == 0 && input > protectedInput
}

// No message contents, credentials or tool payloads survive in the cached estimate.
internal data class ContextBase(
    val uid: String,
    val window: Int?,
    val reserve: Int,
    val fixed: Int,
    val history: Int,
    val ledger: Int
) {
    fun withDraft(draft: Int, webSearch: Boolean): ContextUsage {
        val protected = (fixed.toLong() + draft + if (webSearch) 24 else 0).tokenCount()
        val ledgerRoom = window?.let { ((it.toLong() - reserve - protected) / 3).tokenCount() } ?: ledger
        val input = (protected.toLong() + history + minOf(ledger, ledgerRoom)).tokenCount()
        return ContextUsage(uid, input, reserve, window, protected)
    }
}

internal fun draftTokens(text: String, attachments: List<ChatAttachment>): Int {
    if (text.isEmpty() && attachments.isEmpty()) return 0
    val draft = MessageV2(content = text, platformType = null, attachments = attachments)
    return TokenEstimator.previewTurn(ConversationTurn(draft, null, true))
}

internal fun storedWindow(platform: PlatformV2, capacity: ModelCapacity?): Int? =
    capacity?.overrideContextWindowTokens?.takeIf { it > 0 }
        ?: capacity?.detectedContextWindowTokens?.takeIf { it > 0 }
        ?: ModelConstants.GPT6_CONTEXT_TOKENS.takeIf { ModelConstants.isOfficialGpt6(platform.compatibleType, platform.apiUrl, platform.model) }

internal fun localDefinitions(bindings: List<AgentToolBindingWithConnection>): Map<String, Int> = buildMap {
    val date = CurrentDateTool().definition
    put(date.name, TokenEstimator.estimateToolDefinition(date.name, date.description, date.inputSchema.toString()))
    for (row in bindings) {
        val name = row.binding.toolName
        val connection = row.connection
        when {
            connection != null && connection.type == ToolConnectionType.MCP -> {
                val key = namespaceMcpToolName(connection.alias, name)
                // Before the first discovery, allow for an ordinary description and JSON schema.
                put(key, TokenEstimator.lastDefinitionSize(key) ?: (192 + TokenEstimator.estimateText(key)))
            }
            name == BuiltInAgentTool.READ_URL && row.binding.connectionUid == null -> {
                val read = ReadUrlTool().definition
                put(read.name, TokenEstimator.estimateToolDefinition(read.name, read.description, read.inputSchema.toString()))
            }
            name == "web_search" && connection != null -> put(name, TokenEstimator.lastDefinitionSize(name) ?: 160)
        }
    }
}

private val checkpointJson = Json { ignoreUnknownKeys = true }

private fun ContextCheckpoint.restoreForPreview(
    platform: PlatformV2,
    turns: List<ConversationTurn>,
    tools: List<String>
): SerializedWorkingContext? {
    if (platformUid != platform.uid || endpointModelKey != CompactionKeys.endpointModelKey(platform)) return null
    if (coveredTurnCount !in 0..turns.size) return null
    if (sourcePrefixFingerprint != CompactionKeys.sourceFingerprint(turns.take(coveredTurnCount), platform, toolDefinitionNames = tools)) return null
    val saved = try {
        checkpointJson.decodeFromString(SerializedWorkingContext.serializer(), serializedWorkingContext)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (saved.representation != representation) return null
    return when (representation) {
        CompactionRepresentation.RAW -> null
        CompactionRepresentation.TEXT_SUMMARY -> saved.takeIf { !it.summaryText.isNullOrBlank() && it.nativeItemsJson == null }
        else -> saved.takeIf { it.summaryText == null && validWindow(representation, it.nativeItemsJson) }
    }
}

internal suspend fun estimateContextBase(
    platform: PlatformV2,
    window: Int?,
    users: List<MessageV2>,
    assistants: List<List<MessageV2>>,
    events: Map<String, List<ToolEvent>>,
    definitions: Map<String, Int>,
    checkpoint: ContextCheckpoint?
): ContextBase {
    // The last saved turn is historical on the next send, even if its answer was an error.
    val next = MessageV2(content = "", platformType = null)
    val turns = ContextBuilder().build(users + next, assistants, platform).dropLast(1)
    val restored = checkpoint?.restoreForPreview(platform, turns, definitions.keys.toList())
    val tail = if (restored != null) turns.drop(checkNotNull(checkpoint).coveredTurnCount) else turns
    val summary = restored?.summaryText?.let { TokenEstimator.estimateTurn(summaryTurn(it)) } ?: 0
    val history = tail.sumOf { TokenEstimator.previewTurn(it).toLong() } + summary + TokenEstimator.estimateText(restored?.nativeItemsJson)
    val ledger = loadToolHistory(assistants, platform.uid) { ids -> ids.flatMap { events[it].orEmpty() } }
    val rendered = try {
        ledger.render(window?.div(8) ?: 4096)
    } catch (_: SummaryFailure) {
        ledger.render(4096)
    }
    return ContextBase(
        uid = platform.uid,
        window = window,
        reserve = outputReserveTokens(platform, definitions.isNotEmpty()),
        fixed = (TokenEstimator.estimateText(platform.systemPrompt) + definitions.values.sumOf { it.toLong() }).tokenCount(),
        history = history.tokenCount(),
        ledger = rendered?.let(TokenEstimator::estimateTurn) ?: 0
    )
}
