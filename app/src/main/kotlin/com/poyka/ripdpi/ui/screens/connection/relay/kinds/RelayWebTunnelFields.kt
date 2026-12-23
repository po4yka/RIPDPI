package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayWebTunnelUrl
import com.poyka.ripdpi.ui.feature.connection.relay.RelayUrlField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMiscKindActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage

@Composable
internal fun WebTunnelRelayFields(
    draft: ConnectionDraft,
    actions: RelayMiscKindActions,
    errors: Map<String, String>,
) {
    RelayUrlField(
        field =
            RelayValueField(
                label = stringResource(R.string.relay_webtunnel_url_label),
                errorText = validationMessage(errors[ConnectionFieldRelayWebTunnelUrl]),
            ),
        value = draft.relayWebTunnelUrl,
        onValueChange = actions.onRelayWebTunnelUrlChanged,
    )
}
