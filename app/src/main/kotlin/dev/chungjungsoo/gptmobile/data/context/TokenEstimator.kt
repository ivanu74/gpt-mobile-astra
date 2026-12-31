package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.model.AstraAudio
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment

internal fun Long.tokenCount(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

object TokenEstimator {
    // A planning estimate, not a tokenizer. Count bytes without allocating a copy of tool payloads.
    fun estimateText(text: String?): Int {
        if (text.isNullOrEmpty()) return 0
        var bytes = 0L
        var index = 0
        while (index < text.length) {
            val point = text.codePointAt(index)
            bytes += when {
                point < 0x80 -> 1
                point < 0x800 -> 2
                point in 0xd800..0xdfff -> 1
                point < 0x10000 -> 3
                else -> 4
            }
            index += Character.charCount(point)
        }
        return ((bytes + 3) / 4).tokenCount()
    }

    fun estimateTurn(turn: ConversationTurn): Int = turnTokens(turn, ::estimateAttachment)

    // File size is a hint, not a safe reason to reject a send or trigger paid compaction.
    internal fun previewTurn(turn: ConversationTurn): Int = turnTokens(turn, ::previewAttachment)

    private fun turnTokens(turn: ConversationTurn, attachmentTokens: (ChatAttachment) -> Long): Int {
        val user = turn.userMessage
        val assistant = turn.assistantMessage
        var total = 8L + estimateText(user.content) + user.attachments.sumOf(attachmentTokens)
        if (assistant != null) {
            total += 8L + estimateText(assistant.content) + assistant.attachments.sumOf(attachmentTokens)
        }
        return total.tokenCount()
    }

    private fun previewAttachment(attachment: ChatAttachment): Long {
        if (attachment.isAudio || !AstraDocuments.isDocument(attachment) || attachment.sizeBytes <= 0) return estimateAttachment(attachment)
        val name = attachment.resolvedDisplayName
        val bytes = attachment.sizeBytes.coerceAtMost(AstraDocuments.MAX_BYTES)
        val content = when (name.substringAfterLast('.').lowercase()) {
            "txt", "md" -> (bytes + 3) / 4
            // Compressed documents may include images and fonts. Use a coarse size band, not raw text bytes.
            "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx" -> (bytes / 16).coerceIn(512L, 128_000L)
            else -> (bytes + 2) / 3
        }
        return content + estimateText(name) + 16
    }

    private fun estimateAttachment(attachment: ChatAttachment): Long {
        // About 600 context tokens per minute, distinct from billable audio input.
        if (attachment.isAudio) {
            val duration = attachment.durationMs?.takeIf { it in 1..AstraAudio.MAX_DURATION_MS } ?: AstraAudio.MAX_DURATION_MS
            return (duration + 99) / 100
        }
        val width = attachment.width?.takeIf { it > 0 } ?: 1024
        val height = attachment.height?.takeIf { it > 0 } ?: 1024
        val patches = ((width.toLong() + 31) / 32) * ((height.toLong() + 31) / 32)
        return (patches * 3 + estimateText(attachment.displayName) + 16).coerceAtMost(Int.MAX_VALUE.toLong())
    }

    fun estimateTurns(turns: List<ConversationTurn>): Int = turns.sumOf { estimateTurn(it).toLong() }.tokenCount()

    fun estimateEvidence(evidence: List<ToolEvidence>): Int = evidence.sumOf {
        estimateText(it.toolName).toLong() + estimateText(it.result)
    }.tokenCount()

    // MCP model names include the unique connection alias. Retain only recent sizes, never schemas or credentials.
    private val definitionSizes = LinkedHashMap<String, Int>(128, 0.75f, true)

    internal fun lastDefinitionSize(name: String): Int? = synchronized(definitionSizes) { definitionSizes[name] }

    fun estimateToolDefinition(name: String, description: String, schemaJson: String): Int {
        val tokens = (estimateText(name).toLong() + estimateText(description) + estimateText(schemaJson) + TOOL_DEFINITION_ENVELOPE_TOKENS).tokenCount()
        synchronized(definitionSizes) {
            definitionSizes[name] = tokens
            if (definitionSizes.size > 128) definitionSizes.remove(definitionSizes.keys.first())
        }
        return tokens
    }

    private const val TOOL_DEFINITION_ENVELOPE_TOKENS = 24
}
