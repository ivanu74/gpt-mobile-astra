package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.context.ContextUsage

internal data class ContextMeterState(
    val estimates: List<ContextUsage>,
    val dialogUid: String?,
    val open: (String) -> Unit
)

internal val LocalContextMeter = compositionLocalOf<ContextMeterState?> { null }

internal fun compactTokens(tokens: Int): String = when {
    tokens < 1_000 -> tokens.toString()
    tokens < 10_000 && tokens / 100 % 10 != 0 -> "${tokens / 1_000}.${tokens / 100 % 10}K"
    tokens < 1_000_000 -> "${tokens / 1_000}K"
    tokens / 100_000 % 10 != 0 -> "${tokens / 1_000_000}.${tokens / 100_000 % 10}M"
    else -> "${tokens / 1_000_000}M"
}

// Comparing profiles does not concatenate their histories. Prefer a blocking draft, then the fullest budget.
internal fun List<ContextUsage>.mostConstrained(): ContextUsage? = maxWithOrNull(
    compareBy<ContextUsage> { it.tooLarge }
        .thenBy { usage -> usage.window?.let { (usage.input.toDouble() + usage.reserve) / it } ?: -1.0 }
)

@Composable
internal fun ContextMeterRow(thinking: @Composable () -> Unit) {
    val state = LocalContextMeter.current
    val usage = state?.estimates?.mostConstrained()
    if (state == null || usage == null) {
        thinking()
        return
    }
    val window = usage.window
    val colors = MaterialTheme.colorScheme
    val tint = when {
        window == null -> colors.onSurfaceVariant
        usage.remaining == 0 -> colors.error
        usage.input.toLong() + usage.reserve >= window * 0.85 -> colors.tertiary
        else -> colors.primary
    }
    val label = stringResource(R.string.astra_context_meter, compactTokens(usage.input), window?.let(::compactTokens) ?: "?")
    val description = stringResource(R.string.astra_context_description, usage.input, window?.toString() ?: "?")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { thinking() }
        TextButton(
            onClick = { state.open(usage.uid) },
            modifier = Modifier.semantics { contentDescription = description }
        ) {
            if (window != null) {
                CircularProgressIndicator(
                    progress = { usage.fraction },
                    modifier = Modifier.size(16.dp),
                    color = tint,
                    trackColor = colors.outlineVariant,
                    strokeWidth = 2.dp
                )
            }
            Text(label, Modifier.padding(start = 6.dp), color = tint, style = MaterialTheme.typography.labelMedium)
        }
    }
    UsageWarning(usage, Modifier.padding(horizontal = 12.dp))
}

@Composable
internal fun ContextUsageDetails(window: Int?) {
    val state = LocalContextMeter.current ?: return
    val estimate = state.estimates.firstOrNull { it.uid == state.dialogUid } ?: return
    val usage = estimate.copy(window = window)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.astra_context_input, usage.input), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.astra_context_reserve, usage.reserve), style = MaterialTheme.typography.bodyMedium)
        usage.remaining?.let { Text(stringResource(R.string.astra_context_remaining, it), style = MaterialTheme.typography.bodyMedium) }
        UsageWarning(usage)
    }
}

@Composable
private fun UsageWarning(usage: ContextUsage, modifier: Modifier = Modifier) {
    val message = when {
        usage.tooLarge -> R.string.astra_context_draft_full
        usage.needsCompaction -> R.string.astra_context_compaction_likely
        else -> return
    }
    Text(stringResource(message), modifier, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}
