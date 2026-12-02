package com.poyka.ripdpi.ui.feature.imports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.proxyimport.link.ImportPayload

@Composable
internal fun ClipboardImportNavigation(
    viewModel: ClipboardImportViewModel,
    onImport: (ImportPayload) -> Unit,
) {
    val navigateTo =
        viewModel.uiState
            .collectAsStateWithLifecycle()
            .value.navigateToConfirm ?: return
    LaunchedEffect(navigateTo) {
        viewModel.consumeNavigation()
        onImport(navigateTo)
    }
}
