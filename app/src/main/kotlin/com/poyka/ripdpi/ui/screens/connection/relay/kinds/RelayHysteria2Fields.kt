package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayPassword
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.feature.connection.relay.hysteriaTlsUnverified
import com.poyka.ripdpi.ui.screens.connection.relay.RelayHysteriaActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage

@Composable
internal fun HysteriaRelayFields(
    draft: ConnectionDraft,
    actions: RelayHysteriaActions,
    errors: Map<String, String> = emptyMap(),
) {
    RelayPasswordField(
        label = stringResource(R.string.config_relay_hysteria_password),
        value = draft.relayHysteriaPassword,
        onValueChange = actions.onRelayHysteriaPasswordChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayPassword]),
    )
    if (draft.hysteriaTlsUnverified()) HysteriaUnverifiedTlsWarning()
}

@Composable
internal fun HysteriaAdvancedFields(
    draft: ConnectionDraft,
    actions: RelayHysteriaActions,
) {
    RelayPasswordField(
        label = stringResource(R.string.config_relay_hysteria_salamander),
        value = draft.relayHysteriaSalamanderKey,
        onValueChange = actions.onRelayHysteriaSalamanderKeyChanged,
    )
}
