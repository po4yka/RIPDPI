package com.poyka.ripdpi.ui.feature.diagnostics.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.poyka.ripdpi.ui.components.chrome.RipDpiRemediationCard
import com.poyka.ripdpi.ui.components.indicators.StatusIndicatorTone
import com.poyka.ripdpi.ui.feature.diagnostics.label
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRemediationActionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRemediationLadderUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun DiagnosticsRemediationLadderCard(
    ladder: DiagnosticsRemediationLadderUiModel,
    onAction: (DiagnosticsRemediationActionUiModel) -> Unit,
    modifier: Modifier = Modifier,
    cardTestTag: String? = null,
    actionTestTag: String? = null,
) {
    val steps = remember(ladder.steps) { ladder.steps.map { it.text }.toImmutableList() }
    RipDpiRemediationCard(
        title = ladder.title,
        summary = ladder.summary,
        steps = steps,
        tone =
            when (ladder.tone) {
                DiagnosticsTone.Negative -> StatusIndicatorTone.Error
                DiagnosticsTone.Warning -> StatusIndicatorTone.Warning
                DiagnosticsTone.Positive -> StatusIndicatorTone.Active
                else -> StatusIndicatorTone.Idle
            },
        modifier = modifier,
        cardTestTag = cardTestTag,
        actionLabel = ladder.primaryAction.label,
        onAction = { onAction(ladder.primaryAction) },
        actionTestTag = actionTestTag,
    )
}
