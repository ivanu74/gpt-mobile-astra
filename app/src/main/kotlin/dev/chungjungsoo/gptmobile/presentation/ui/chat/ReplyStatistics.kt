package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.model.ReplyMetrics

@Composable
internal fun ReplyStatistics(metrics: ReplyMetrics) {
    var open by remember(metrics) { mutableStateOf(false) }
    val input = metrics.input?.toString() ?: "—"
    val output = metrics.output?.toString() ?: "—"
    val speed = metrics.tokensPerSecond?.let { stringResource(R.string.astra_rate, it) }
    TextButton(modifier = Modifier.padding(horizontal = 8.dp), onClick = { open = true }) {
        Text(listOfNotNull("↓ $input", "↑ $output", speed, metrics.estimate?.totalUsd?.let { "≈ $$it" }).joinToString("   ·   "), style = MaterialTheme.typography.labelMedium)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.astra_metrics)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.astra_input, input))
                    metrics.cached?.let { Text(stringResource(R.string.astra_cached, it)) }
                    Text(stringResource(R.string.astra_output, output))
                    metrics.reasoning?.let { Text(stringResource(R.string.astra_reasoning_count, it)) }
                    metrics.firstTextMillis?.let { Text(stringResource(R.string.astra_first_text, it / 1000.0)) }
                    Text(stringResource(R.string.astra_elapsed, metrics.elapsedMillis / 1000.0))
                    speed?.let { Text(stringResource(R.string.astra_average, it)) }
                    ReplyCostDetails(metrics.estimate)
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) } }
        )
    }
}
