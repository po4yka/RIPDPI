package com.poyka.ripdpi.ui.screens.connection.profiles

import androidx.compose.runtime.Composable
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun ProfileUtilityRoute(
    onBack: () -> Unit,
    onImportProfile: (() -> Unit)? = null,
    viewModel: ProfileUtilityViewModel = hiltViewModel(),
) {
    ProfileUtilityScreen(
        viewModel.uiState.collectAsStateWithLifecycle().value,
        onBack,
        ProfileUtilityActions(
            viewModel::favorite,
            viewModel::check,
            viewModel::checkAndSelect,
            viewModel::cancel,
            viewModel::retryCleanup,
            viewModel::updateUrl,
            viewModel::checkAndSelectFastest,
            retryCatalog = viewModel::retryCatalog,
            resumeAutomatic = viewModel::resumeAutomatic,
            importProfile = onImportProfile,
        ),
    )
}
