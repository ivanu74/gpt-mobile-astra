package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.model.ReplyEstimate

@Composable
internal fun ReplyCostDetails(estimate: ReplyEstimate?) {
    if (estimate == null) {
        Text(stringResource(R.string.astra_cost_unavailable))
        return
    }
    Text(stringResource(R.string.astra_service_tier, estimate.tiers.joinToString()))
    Text(stringResource(R.string.astra_estimated_cost, estimate.totalUsd))
    if (estimate.searches > 0) {
        Text(stringResource(R.string.astra_search_fees, estimate.searches, estimate.searchUsd))
    }
}
