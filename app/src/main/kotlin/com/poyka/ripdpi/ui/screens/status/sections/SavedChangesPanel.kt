package com.poyka.ripdpi.ui.screens.status.sections

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.ui.feature.home.StatusAppliedConfigurationUiState
import com.poyka.ripdpi.ui.screens.status.MainViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The Status reconnect panel for a settings screen. It exists only while the running session has not picked up the
 * saved settings, so an edit made while connected never looks applied.
 */
@Composable
internal fun savedChangesPanel(viewModel: MainViewModel): (@Composable () -> Unit)? {
    val applied = remember(viewModel) { viewModel.uiState.map { it.appliedConfiguration }.distinctUntilChanged() }
    val state by applied.collectAsStateWithLifecycle(StatusAppliedConfigurationUiState())
    if (!state.visible || !(state.pending || state.reconnecting)) return null
    return {
        StatusAppliedConfigurationPanel(
            state = state,
            onReconnect = viewModel.onReconnectSavedConfiguration,
            onCancelReconnect = viewModel.onCancelConfigurationReconnect,
        )
    }
}

@Composable
internal fun ShowSavedChangesAtTop(
    panel: (@Composable () -> Unit)?,
    listState: LazyListState,
) {
    val shown = panel != null
    LaunchedEffect(shown) {
        if (shown && listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
    }
}

internal fun LazyListScope.savedChangesItem(panel: (@Composable () -> Unit)?) {
    panel?.let { content -> item(key = "saved_changes") { content() } }
}
