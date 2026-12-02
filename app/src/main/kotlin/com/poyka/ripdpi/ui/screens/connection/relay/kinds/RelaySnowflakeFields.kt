package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.relay.RelayHostField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayUrlField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMiscKindActions

@Composable
internal fun SnowflakeRelayFields(
    draft: ConnectionDraft,
    actions: RelayMiscKindActions,
) {
    RelayUrlField(
        field = RelayValueField(label = stringResource(R.string.relay_snowflake_broker_url_label)),
        value = draft.relaySnowflakeBrokerUrl,
        onValueChange = actions.onRelaySnowflakeBrokerUrlChanged,
    )
    RelayHostField(
        field = RelayValueField(label = stringResource(R.string.relay_snowflake_front_domain_label)),
        value = draft.relaySnowflakeFrontDomain,
        onValueChange = actions.onRelaySnowflakeFrontDomainChanged,
    )
}
