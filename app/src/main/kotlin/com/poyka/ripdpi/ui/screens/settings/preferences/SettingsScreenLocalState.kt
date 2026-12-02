package com.poyka.ripdpi.ui.screens.settings.preferences

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState

private const val BackupPinLength = 4

@Composable
internal fun rememberSettingsScreenLocalState(uiState: SettingsUiState): SettingsScreenLocalState {
    var showResetConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var showBiometricConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var showPinRequiredDialog by rememberSaveable { mutableStateOf(false) }
    // The PIN-required dialog asks for a PIN, so the editor must stay reachable after it.
    var backupPinRequested by rememberSaveable { mutableStateOf(false) }
    var backupPinDraft by remember { mutableStateOf("") }
    var communityApiUrlDraft by rememberSaveable(uiState.communityApiUrl) {
        mutableStateOf(uiState.communityApiUrl)
    }
    val pinErrorText =
        when {
            backupPinDraft.isNotEmpty() && backupPinDraft.length < BackupPinLength -> {
                stringResource(R.string.settings_backup_pin_error)
            }

            else -> {
                null
            }
        }

    return SettingsScreenLocalState(
        showResetConfirmDialog = showResetConfirmDialog,
        onShowResetConfirmDialogChanged = { showResetConfirmDialog = it },
        showBiometricConfirmDialog = showBiometricConfirmDialog,
        onShowBiometricConfirmDialogChanged = { showBiometricConfirmDialog = it },
        showPinRequiredDialog = showPinRequiredDialog,
        onShowPinRequiredDialogChanged = { show ->
            showPinRequiredDialog = show
            if (show) backupPinRequested = true
        },
        backupPinDraft = backupPinDraft,
        onBackupPinDraftChanged = { next ->
            backupPinDraft = next.filter(Char::isDigit).take(BackupPinLength)
        },
        onBackupPinDraftCleared = { backupPinDraft = "" },
        pinErrorText = pinErrorText,
        canSaveBackupPin = backupPinDraft.length == BackupPinLength,
        showBackupPinEditor =
            uiState.biometricEnabled || uiState.hasBackupPin || backupPinRequested || backupPinDraft.isNotBlank(),
        communityApiUrlDraft = communityApiUrlDraft,
        onCommunityApiUrlDraftChanged = { communityApiUrlDraft = it },
    )
}

@Stable
internal data class SettingsScreenLocalState(
    val showResetConfirmDialog: Boolean,
    val onShowResetConfirmDialogChanged: (Boolean) -> Unit,
    val showBiometricConfirmDialog: Boolean,
    val onShowBiometricConfirmDialogChanged: (Boolean) -> Unit,
    val showPinRequiredDialog: Boolean,
    val onShowPinRequiredDialogChanged: (Boolean) -> Unit,
    val backupPinDraft: String,
    val onBackupPinDraftChanged: (String) -> Unit,
    val onBackupPinDraftCleared: () -> Unit,
    val pinErrorText: String?,
    val canSaveBackupPin: Boolean,
    val showBackupPinEditor: Boolean,
    val communityApiUrlDraft: String,
    val onCommunityApiUrlDraftChanged: (String) -> Unit,
)
