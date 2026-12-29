package dev.chungjungsoo.gptmobile.data.context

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

    fun estimateTurn(turn: ConversationTurn): Int {
        val user = turn.userMessage
        val assistant = turn.assistantMessage
        var total = 8L + estimateText(user.content) + user.attachments.sumOf(::estimateAttachment)
        if (assistant != null) {
            total += 8L + estimateText(assistant.content) + assistant.attachments.sumOf(::estimateAttachment)
        }
        return total.tokenCount()
    }

    private fun estimateAttachment(attachment: ChatAttachment): Long {
        val width = attachment.width?.takeIf { it > 0 } ?: 1024
        val height = attachment.height?.takeIf { it > 0 } ?: 1024
        val patches = ((width.toLong() + 31) / 32) * ((height.toLong() + 31) / 32)
        return (patches * 3 + estimateText(attachment.displayName) + 16).coerceAtMost(Int.MAX_VALUE.toLong())
    }

    fun estimateTurns(turns: List<ConversationTurn>): Int = turns.sumOf { estimateTurn(it).toLong() }.tokenCount()

    fun estimateEvidence(evidence: List<ToolEvidence>): Int = evidence.sumOf {
        estimateText(it.toolName).toLong() + estimateText(it.result)
    }.tokenCount()

    fun estimateToolDefinition(name: String, description: String, schemaJson: String): Int = (estimateText(name).toLong() + estimateText(description) + estimateText(schemaJson) + TOOL_DEFINITION_ENVELOPE_TOKENS).tokenCount()

    private const val TOOL_DEFINITION_ENVELOPE_TOKENS = 24
}
