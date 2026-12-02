package com.poyka.ripdpi.ui.feature.diagnostics.tools

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class DiagnosticsPluggableTransportState {
    Idle,
    Running,
    Complete,
    Disabled,
    Failed,
}

@Immutable
data class DiagnosticsPluggableTransportRowUiModel(
    val label: String,
    val status: String,
    val detail: String,
    val tone: DiagnosticsTone,
    @param:StringRes val statusResId: Int? = null,
    @param:StringRes val labelResId: Int? = null,
    @param:StringRes val detailResId: Int? = null,
)

@Stable
data class DiagnosticsPluggableTransportToolUiModel(
    val state: DiagnosticsPluggableTransportState = DiagnosticsPluggableTransportState.Idle,
    val summary: String = "",
    val rows: ImmutableList<DiagnosticsPluggableTransportRowUiModel> = persistentListOf(),
    val errorMessage: String? = null,
    val privacyModeEnabled: Boolean = false,
    @param:StringRes val summaryResId: Int? = null,
)
