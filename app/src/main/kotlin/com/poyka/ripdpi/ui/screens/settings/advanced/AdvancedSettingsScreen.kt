package com.poyka.ripdpi.ui.screens.settings.advanced

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.poyka.ripdpi.ui.debug.TrackRecomposition
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.HostPackApplyDialog
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.defaultHostPackTargetMode
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedNotice
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.HostPackApplyDialogDefaultMode
import com.poyka.ripdpi.ui.screens.settings.providers.WarpEnrollmentUiState

@Composable
internal fun AdvancedSettingsScreen(
    uiState: SettingsUiState,
    hostPackCatalog: HostPackCatalogUiState,
    strategyPackCatalog: StrategyPackCatalogUiState,
    notice: AdvancedNotice?,
    actions: AdvancedSettingsActions,
    modifier: Modifier = Modifier,
    warpEnrollment: WarpEnrollmentUiState = WarpEnrollmentUiState(),
    savedChanges: (@Composable () -> Unit)? = null,
) {
    TrackRecomposition("AdvancedSettingsScreen")
    val contentState = rememberAdvancedSettingsContentState(uiState)
    var pendingHostPackId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedHostPackTargetMode by rememberSaveable { mutableStateOf(defaultHostPackTargetMode(uiState)) }
    var selectedHostPackApplyMode by rememberSaveable { mutableStateOf(HostPackApplyDialogDefaultMode) }

    val pendingHostPack = pendingHostPackId?.let { id -> hostPackCatalog.presets.find { it.id == id } }

    pendingHostPack?.let { preset ->
        HostPackApplyDialog(
            uiState = uiState,
            preset = preset,
            targetMode = selectedHostPackTargetMode,
            applyMode = selectedHostPackApplyMode,
            onTargetModeChanged = { selectedHostPackTargetMode = it },
            onApplyModeChanged = { selectedHostPackApplyMode = it },
            onDismiss = { pendingHostPackId = null },
            onApply = {
                actions.onApplyHostPackPreset(
                    preset,
                    selectedHostPackTargetMode,
                    selectedHostPackApplyMode,
                )
                pendingHostPackId = null
            },
        )
    }

    AdvancedSettingsContent(
        uiState = uiState,
        warpEnrollment = warpEnrollment,
        hostPackCatalog = hostPackCatalog,
        strategyPackCatalog = strategyPackCatalog,
        notice = notice,
        savedChanges = savedChanges,
        actions = actions,
        contentState = contentState,
        pendingHostPack = pendingHostPack,
        onPresetSelected = { preset ->
            selectedHostPackTargetMode = defaultHostPackTargetMode(uiState)
            selectedHostPackApplyMode = HostPackApplyDialogDefaultMode
            pendingHostPackId = preset.id
        },
        modifier = modifier,
    )
}
