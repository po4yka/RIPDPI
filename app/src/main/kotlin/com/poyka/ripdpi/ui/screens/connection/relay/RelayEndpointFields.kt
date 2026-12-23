package com.poyka.ripdpi.ui.screens.connection.relay

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayKindSnell
import com.poyka.ripdpi.ui.components.inputs.ParameterHelp
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayServer
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayServerName
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayServerPort
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayHostField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPortField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField

@Composable
internal fun RelayEndpointFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayEndpointActions,
) {
    RelayHostField(
        field =
            RelayValueField(
                label = stringResource(R.string.config_relay_server),
                errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayServer]),
            ),
        value = draft.relayServer,
        onValueChange = actions.onRelayServerChanged,
    )
    RelayPortField(
        field =
            RelayValueField(
                label = stringResource(R.string.config_relay_server_port),
                errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayServerPort]),
            ),
        value = draft.relayServerPort,
        onValueChange = actions.onRelayServerPortChanged,
    )
    if (draft.relayKind == RelayKindSnell) return
    RelayHostField(
        field =
            RelayValueField(
                label = stringResource(R.string.config_relay_server_name),
                errorText =
                    validationMessage(
                        uiState.validationErrors[ConnectionFieldRelayServerName],
                        ParameterHelp.TlsServerName,
                    ),
                help = ParameterHelp.TlsServerName,
            ),
        value = draft.relayServerName,
        onValueChange = actions.onRelayServerNameChanged,
    )
}
