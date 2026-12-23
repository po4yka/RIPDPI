package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayShadowTlsInnerProfile
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayShadowTlsPassword
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMiscKindActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage

@Composable
internal fun ShadowTlsRelayFields(
    draft: ConnectionDraft,
    actions: RelayMiscKindActions,
    errors: Map<String, String>,
) {
    RipDpiTextField(
        value = draft.relayShadowTlsInnerProfileId,
        onValueChange = actions.onRelayShadowTlsInnerProfileIdChanged,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.config_relay_shadowtls_inner_profile_id),
                errorText = validationMessage(errors[ConnectionFieldRelayShadowTlsInnerProfile]),
            ),
    )
    RelayPasswordField(
        label = stringResource(R.string.config_relay_shadowtls_password),
        value = draft.relayShadowTlsPassword,
        onValueChange = actions.onRelayShadowTlsPasswordChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayShadowTlsPassword]),
    )
}
