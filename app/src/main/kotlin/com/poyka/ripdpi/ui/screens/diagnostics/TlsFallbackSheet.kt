package com.poyka.ripdpi.ui.screens.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.RipDpiCardVariant
import com.poyka.ripdpi.ui.components.feedback.RipDpiBottomSheet
import com.poyka.ripdpi.ui.screens.diagnostics.state.TlsFallbackState
import com.poyka.ripdpi.ui.screens.diagnostics.state.TlsFallbackUiState
import com.poyka.ripdpi.ui.screens.diagnostics.state.TlsFallbackViewModel
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

internal fun LazyListScope.tlsFallbackItem(onOpen: () -> Unit) {
    item(key = "tls_fallback") {
        RipDpiCard(variant = RipDpiCardVariant.Tonal, onClick = onOpen) {
            Text(stringResource(R.string.tls_fallback_title), style = RipDpiThemeTokens.type.bodyEmphasis)
        }
    }
}

@Composable
internal fun TlsFallbackSheet(
    onDismiss: () -> Unit,
    viewModel: TlsFallbackViewModel = hiltViewModel(),
) {
    val form = viewModel.form
    val state by form.state.collectAsStateWithLifecycle()
    DisposableEffect(form) { onDispose { form.cancelMeasurement() } }
    TlsFallbackSheetContent(
        state = state,
        onAddressChanged = form::onAddressChanged,
        onPortChanged = form::onPortChanged,
        onServerNameChanged = form::onServerNameChanged,
        onAction = { if (state.fallback == TlsFallbackState.Measuring) form.cancelMeasurement() else form.measure() },
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TlsFallbackSheetContent(
    state: TlsFallbackUiState,
    onAddressChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onServerNameChanged: (String) -> Unit,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    RipDpiBottomSheet(onDismissRequest = onDismiss, title = stringResource(R.string.tls_fallback_title)) {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            NodeAddressTargetFields(
                state.address,
                state.port,
                state.serverName,
                onAddressChanged,
                onPortChanged,
                onServerNameChanged,
            )
            TlsFallbackMeasurementSection(state, onAction)
        }
    }
}
