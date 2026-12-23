package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayCloudflareTunnelModeConsumeExisting
import com.poyka.ripdpi.data.RelayCloudflareTunnelModePublishLocalOrigin
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayCloudflarePublishOrigin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayCloudflareTunnelToken
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayUrlField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayKindChip
import com.poyka.ripdpi.ui.screens.connection.relay.RelayVlessActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudflareTunnelRelayFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayVlessActions,
) {
    Text(
        text = stringResource(R.string.relay_cloudflare_tunnel_caption),
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.mutedForeground,
    )
    Text(
        text = stringResource(R.string.relay_cloudflare_tunnel_mode_label),
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.mutedForeground,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
    ) {
        RelayKindChip(
            selectedKind = draft.relayCloudflareTunnelMode,
            kind = RelayCloudflareTunnelModeConsumeExisting,
            label = stringResource(R.string.relay_cloudflare_mode_consume_existing),
            onRelayKindChanged = actions.onRelayCloudflareTunnelModeChanged,
        )
        RelayKindChip(
            selectedKind = draft.relayCloudflareTunnelMode,
            kind = RelayCloudflareTunnelModePublishLocalOrigin,
            label = stringResource(R.string.relay_cloudflare_mode_publish_local),
            onRelayKindChanged = actions.onRelayCloudflareTunnelModeChanged,
        )
    }
    if (draft.relayCloudflareTunnelMode == RelayCloudflareTunnelModePublishLocalOrigin) {
        CloudflareLocalOriginFields(draft = draft, uiState = uiState, actions = actions)
    }
    VlessUuidField(draft = draft, actions = actions, errors = uiState.validationErrors)
}

@Composable
private fun CloudflareLocalOriginFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayVlessActions,
) {
    RelayUrlField(
        field =
            RelayValueField(
                label = stringResource(R.string.relay_cloudflare_local_origin_url_label),
                errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayCloudflarePublishOrigin]),
            ),
        value = draft.relayCloudflarePublishLocalOriginUrl,
        onValueChange = actions.onRelayCloudflarePublishLocalOriginUrlChanged,
    )
    RipDpiTextField(
        value = draft.relayCloudflareCredentialsRef,
        onValueChange = actions.onRelayCloudflareCredentialsRefChanged,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.relay_cloudflare_credentials_reference_label),
            ),
    )
    RelayPasswordField(
        label = stringResource(R.string.relay_cloudflare_tunnel_token_label),
        value = draft.relayCloudflareTunnelToken,
        onValueChange = actions.onRelayCloudflareTunnelTokenChanged,
        errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayCloudflareTunnelToken]),
        helperText = stringResource(R.string.relay_cloudflare_tunnel_token_helper),
    )
    RelayPasswordField(
        label = stringResource(R.string.relay_cloudflare_named_tunnel_credentials_label),
        value = draft.relayCloudflareTunnelCredentialsJson,
        onValueChange = actions.onRelayCloudflareTunnelCredentialsJsonChanged,
    )
}
