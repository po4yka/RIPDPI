package com.poyka.ripdpi.ui.screens.connection.relay.masque

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayMasqueAuthModeBearer
import com.poyka.ripdpi.data.RelayMasqueAuthModeCloudflareMtls
import com.poyka.ripdpi.data.RelayMasqueAuthModeNone
import com.poyka.ripdpi.data.RelayMasqueAuthModePreshared
import com.poyka.ripdpi.data.RelayMasqueAuthModePrivacyPass
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassBuildStatus
import com.poyka.ripdpi.ui.components.inputs.RipDpiChip
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMasqueActions
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MasqueAuthModeRow(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayMasqueActions,
) {
    val spacing = RipDpiThemeTokens.spacing
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        MasqueAuthModeChip(
            draft.relayMasqueAuthMode,
            RelayMasqueAuthModeNone,
            R.string.config_relay_masque_auth_none,
            actions.onRelayMasqueAuthModeChanged,
        )
        MasqueAuthModeChip(
            draft.relayMasqueAuthMode,
            RelayMasqueAuthModeBearer,
            R.string.config_relay_masque_auth_bearer,
            actions.onRelayMasqueAuthModeChanged,
        )
        MasqueAuthModeChip(
            draft.relayMasqueAuthMode,
            RelayMasqueAuthModePreshared,
            R.string.config_relay_masque_auth_preshared,
            actions.onRelayMasqueAuthModeChanged,
        )
        MasqueAuthModeChip(
            draft.relayMasqueAuthMode,
            RelayMasqueAuthModeCloudflareMtls,
            R.string.config_relay_masque_auth_cloudflare_direct,
            actions.onRelayMasqueAuthModeChanged,
        )
        if (uiState.supportsMasquePrivacyPass) {
            MasqueAuthModeChip(
                draft.relayMasqueAuthMode,
                RelayMasqueAuthModePrivacyPass,
                R.string.config_relay_masque_auth_privacy_pass,
                actions.onRelayMasqueAuthModeChanged,
            )
        }
    }
}

@Composable
internal fun MasquePrivacyPassStatus(uiState: ConnectionUiState) {
    val statusText =
        if (!uiState.supportsMasquePrivacyPass) {
            when (uiState.masquePrivacyPassBuildStatus) {
                MasquePrivacyPassBuildStatus.Available -> {
                    stringResource(R.string.config_relay_masque_privacy_pass_available)
                }

                MasquePrivacyPassBuildStatus.MissingProviderUrl -> {
                    stringResource(R.string.config_relay_masque_privacy_pass_missing_provider)
                }

                MasquePrivacyPassBuildStatus.InvalidProviderUrl -> {
                    stringResource(R.string.config_relay_masque_privacy_pass_invalid_provider)
                }
            }
        } else {
            stringResource(R.string.config_relay_masque_privacy_pass_available)
        }
    Text(
        text = statusText,
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.mutedForeground,
    )
}

@Composable
private fun MasqueAuthModeChip(
    selectedMode: String,
    mode: String,
    labelRes: Int,
    onRelayMasqueAuthModeChanged: (String) -> Unit,
) {
    RipDpiChip(
        text = stringResource(labelRes),
        selected = selectedMode == mode,
        onClick = { onRelayMasqueAuthModeChanged(mode) },
    )
}
