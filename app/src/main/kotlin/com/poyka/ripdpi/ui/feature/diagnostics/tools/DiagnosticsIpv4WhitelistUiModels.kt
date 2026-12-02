package com.poyka.ripdpi.ui.feature.diagnostics.tools

import androidx.compose.runtime.Stable
import com.poyka.ripdpi.diagnostics.dpi.subnet.WhitelistedSubnetResult
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class DiagnosticsIpv4WhitelistState {
    Idle,
    Running,
    Complete,
    Failed,
}

@Stable
data class DiagnosticsIpv4WhitelistToolUiModel(
    val state: DiagnosticsIpv4WhitelistState = DiagnosticsIpv4WhitelistState.Idle,
    val summary: String = "",
    val metrics: ImmutableList<DiagnosticsMetricUiModel> = persistentListOf(),
    val rows: ImmutableList<WhitelistedSubnetResult> = persistentListOf(),
    val csv: String = "",
    val errorMessage: String? = null,
)
