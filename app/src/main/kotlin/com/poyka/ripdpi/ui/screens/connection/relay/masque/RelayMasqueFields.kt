package com.poyka.ripdpi.ui.screens.connection.relay.masque

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayMasqueAuthModeCloudflareMtls
import com.poyka.ripdpi.data.RelayMasqueAuthModeNone
import com.poyka.ripdpi.data.RelayMasqueAuthModePrivacyPass
import com.poyka.ripdpi.ui.components.inputs.RipDpiSwitch
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueAuthMode
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueToken
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueUrl
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayUrlField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMasqueActions
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.RelayChoiceError
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage

@Composable
internal fun MasqueRelayFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayMasqueActions,
) {
    RelayUrlField(
        field =
            RelayValueField(
                label = stringResource(R.string.config_relay_masque_url),
                errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayMasqueUrl]),
            ),
        value = draft.relayMasqueUrl,
        onValueChange = actions.onRelayMasqueUrlChanged,
    )
    RipDpiTextField(
        value = draft.relayMasqueRootCertificatePem,
        onValueChange = actions.onRelayMasqueRootCertificatePemChanged,
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.config_relay_masque_root_certificate)),
        behavior = RipDpiTextFieldBehavior(singleLine = false),
    )
    MasqueAuthModeRow(draft = draft, uiState = uiState, actions = actions)
    RelayChoiceError(uiState.validationErrors[ConnectionFieldRelayMasqueAuthMode])
    MasquePrivacyPassStatus(uiState)
    if (draft.showsMasqueTokenField()) {
        RelayPasswordField(
            label = stringResource(R.string.config_relay_masque_token),
            value = draft.relayMasqueAuthToken,
            onValueChange = actions.onRelayMasqueAuthTokenChanged,
            errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayMasqueToken]),
        )
    }
    if (draft.relayMasqueAuthMode == RelayMasqueAuthModeCloudflareMtls) {
        MasqueCloudflareMtlsFields(draft = draft, actions = actions, errors = uiState.validationErrors)
    }
    RipDpiSwitch(
        checked = draft.relayMasqueUseHttp2Fallback,
        onCheckedChange = actions.onRelayMasqueUseHttp2FallbackChanged,
        label = stringResource(R.string.config_relay_masque_http2),
    )
}

private fun ConnectionDraft.showsMasqueTokenField(): Boolean =
    relayMasqueAuthMode != RelayMasqueAuthModeNone &&
        relayMasqueAuthMode != RelayMasqueAuthModePrivacyPass &&
        relayMasqueAuthMode != RelayMasqueAuthModeCloudflareMtls
