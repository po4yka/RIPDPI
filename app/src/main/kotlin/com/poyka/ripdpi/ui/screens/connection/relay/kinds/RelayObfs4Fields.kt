package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.inputs.RipDpiConfigTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayBridgeLine
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMiscKindActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage

@Composable
internal fun Obfs4RelayFields(
    draft: ConnectionDraft,
    actions: RelayMiscKindActions,
    errors: Map<String, String>,
) {
    RipDpiConfigTextField(
        value = draft.relayPtBridgeLine,
        onValueChange = actions.onRelayPtBridgeLineChanged,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.relay_tor_bridge_line_label),
                helperText = stringResource(R.string.config_relay_obfs4_bridge_line_helper),
                errorText = validationMessage(errors[ConnectionFieldRelayBridgeLine]),
            ),
    )
}
