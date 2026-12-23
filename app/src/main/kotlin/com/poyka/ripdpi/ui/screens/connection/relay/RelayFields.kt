package com.poyka.ripdpi.ui.screens.connection.relay

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.data.RelayFinalmaskTypeOff
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindObfs4
import com.poyka.ripdpi.data.RelayKindShadowTlsV3
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindSnell
import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindTuicV5
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayKindWebTunnel
import com.poyka.ripdpi.ui.components.inputs.RipDpiChip
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAnyTlsPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmask
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskFragmentBytes
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskRange
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopInterval
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopPorts
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayLocalSocksPort
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueTcpProtocol
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayUdp
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessFingerprint
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessFlow
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessTransport
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayXhttpMaxConnections
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayXhttpMode
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.relay.supportsFinalmask
import com.poyka.ripdpi.ui.screens.connection.relay.chain.RelayChainFields
import com.poyka.ripdpi.ui.screens.connection.relay.finalmask.RelayFinalmaskFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.AnyTlsRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.CloudflareTunnelRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.HysteriaAdvancedFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.HysteriaOptionFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.HysteriaRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.MasqueTcpProtocolField
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.NaiveProxyRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.Obfs4RelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.RelayChoiceError
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.RelayPinField
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.ShadowTlsRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.SnellRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.SnowflakeRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.TorRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.TuicAdvancedFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.TuicRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.VlessFlowFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.VlessOptionFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.VlessRealityRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.VlessTransportFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.WebTunnelRelayFields
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.XhttpFields
import com.poyka.ripdpi.ui.screens.connection.relay.masque.MasqueRelayFields

/**
 * Relay kind and finalmask configuration fields for the Mode Editor.
 *
 * All finalmask parameters from [com.poyka.ripdpi.data.ResolvedRelayFinalmaskConfig]
 * are intentionally exposed as explicit typed UI fields:
 * - [RelayFinalmaskTypeHeaderCustom]: header_hex, trailer_hex, rand_range
 * - [RelayFinalmaskTypeSudoku]: sudoku_seed
 * - [RelayFinalmaskTypeFragment]: fragment_packets, fragment_min_bytes, fragment_max_bytes
 * - [RelayFinalmaskTypeNoise]: rand_range
 *
 * The `chain_dsl` text-field in the Engine section is a separate DPI bypass strategy DSL
 * and does NOT accept finalmask parameters. See docs/architecture/README.md#desync-and-relay-rules.
 */
@Composable
internal fun RelayKindFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayKindFieldActions = RelayKindFieldActions(),
) {
    RelayFieldsContent(draft = draft, uiState = uiState, actions = actions)
}

@Composable
internal fun RelayFieldsContent(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayKindFieldActions = RelayKindFieldActions(),
) {
    RelayStandardEndpointFields(draft = draft, uiState = uiState, actions = actions.endpoint)
    when (draft.relayKind) {
        RelayKindVlessReality -> {
            VlessRealityRelayFields(draft = draft, actions = actions.vless, errors = uiState.validationErrors)
        }

        RelayKindVless -> {
            VlessPlainRelayFields(draft = draft, actions = actions.vless, errors = uiState.validationErrors)
        }

        RelayKindTrojan -> {
            TrojanRelayFields(draft = draft, actions = actions.additional, errors = uiState.validationErrors)
        }

        RelayKindShadowsocks -> {
            ShadowsocksRelayFields(draft = draft, actions = actions.additional, errors = uiState.validationErrors)
        }

        RelayKindSnell -> {
            SnellRelayFields(draft = draft, actions = actions.additional, errors = uiState.validationErrors)
        }

        RelayKindGoogleAppsScript -> {
            AppsScriptRelayFields(draft = draft, actions = actions.additional, errors = uiState.validationErrors)
        }

        RelayKindCloudflareTunnel -> {
            CloudflareTunnelRelayFields(
                draft = draft,
                uiState = uiState,
                actions = actions.vless,
            )
        }

        RelayKindAnyTls -> {
            AnyTlsRelayFields(draft, actions.onAnyTlsPasswordChanged, errors = uiState.validationErrors)
        }

        RelayKindHysteria2 -> {
            HysteriaRelayFields(draft = draft, actions = actions.hysteria, errors = uiState.validationErrors)
        }

        RelayKindTuicV5 -> {
            TuicRelayFields(draft = draft, actions = actions.tuic, errors = uiState.validationErrors)
        }

        RelayKindChainRelay -> {
            RelayChainFields(
                draft = draft,
                uiState = uiState,
                onRelayChainHopProfileIdChanged = actions.chain.onRelayChainHopProfileIdChanged,
                onRelayChainHopAdded = actions.chain.onRelayChainHopAdded,
                onRelayChainHopRemoved = actions.chain.onRelayChainHopRemoved,
                onRelayChainHopMoved = actions.chain.onRelayChainHopMoved,
            )
        }

        RelayKindMasque -> {
            MasqueRelayFields(draft = draft, uiState = uiState, actions = actions.masque)
        }

        RelayKindShadowTlsV3 -> {
            ShadowTlsRelayFields(draft = draft, actions = actions.misc, errors = uiState.validationErrors)
        }

        RelayKindNaiveProxy -> {
            NaiveProxyRelayFields(draft = draft, uiState = uiState, actions = actions.misc)
        }

        RelayKindSnowflake -> {
            SnowflakeRelayFields(draft = draft, actions = actions.misc, errors = uiState.validationErrors)
        }

        RelayKindWebTunnel -> {
            WebTunnelRelayFields(draft = draft, actions = actions.misc, errors = uiState.validationErrors)
        }

        RelayKindObfs4 -> {
            Obfs4RelayFields(draft = draft, actions = actions.misc, errors = uiState.validationErrors)
        }

        RelayKindTor -> {
            TorRelayFields(draft = draft, actions = actions.misc, errors = uiState.validationErrors)
        }
    }
}

/** Error keys of the fields [RelayKindAdvancedFields] and the editor's Advanced group show. */
internal val RelayAdvancedErrorKeys =
    setOf(
        ConnectionFieldRelayVlessTransport,
        ConnectionFieldRelayVlessFlow,
        ConnectionFieldRelayXhttpMode,
        ConnectionFieldRelayFinalmask,
        ConnectionFieldRelayFinalmaskRange,
        ConnectionFieldRelayFinalmaskFragmentBytes,
        ConnectionFieldRelayUdp,
        ConnectionFieldRelayLocalSocksPort,
        ConnectionFieldRelayHysteriaPin,
        ConnectionFieldRelayHysteriaHopPorts,
        ConnectionFieldRelayHysteriaHopInterval,
        ConnectionFieldRelayAnyTlsPin,
        ConnectionFieldRelayVlessFingerprint,
        ConnectionFieldRelayXhttpMaxConnections,
        ConnectionFieldRelayMasqueTcpProtocol,
    )

/** The kind's fields most profiles leave at their default; the editor shows them under Advanced. */
@Composable
internal fun RelayKindAdvancedFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayKindFieldActions = RelayKindFieldActions(),
) {
    val errors = uiState.validationErrors
    when (draft.relayKind) {
        RelayKindVlessReality -> {
            VlessTransportFields(draft = draft, actions = actions.vless, errors = errors)
            VlessOptionFields(draft = draft, actions = actions.additional, errors = errors)
        }

        RelayKindCloudflareTunnel -> {
            VlessTransportFields(draft = draft, actions = actions.vless, errors = errors)
        }

        RelayKindVless -> {
            // Plain VLESS has no transport picker; an imported transport it cannot run is reported here.
            RelayChoiceError(errors[ConnectionFieldRelayVlessTransport])
            VlessFlowFields(draft, actions.vless, errors)
            XhttpFields(draft, actions.vless, errors)
            VlessOptionFields(draft = draft, actions = actions.additional, errors = errors)
        }

        RelayKindTrojan -> {
            TrojanAdvancedFields(draft = draft, actions = actions.additional)
        }

        RelayKindHysteria2 -> {
            HysteriaAdvancedFields(draft = draft, actions = actions.hysteria)
            HysteriaOptionFields(draft = draft, actions = actions.additional, errors = errors)
        }

        RelayKindAnyTls -> {
            RelayPinField(
                value = draft.relayAnyTlsPinSha256,
                onValueChange = actions.additional.onAnyTlsPinChanged,
                errorText = validationMessage(errors[ConnectionFieldRelayAnyTlsPin]),
            )
        }

        RelayKindMasque -> {
            MasqueTcpProtocolField(draft = draft, actions = actions.additional, errors = errors)
        }

        RelayKindTuicV5 -> {
            TuicAdvancedFields(draft = draft, actions = actions.tuic)
        }
    }
    RelaySupportedFinalmaskFields(draft = draft, uiState = uiState, actions = actions.finalmask)
}

@Composable
private fun RelaySupportedFinalmaskFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayFinalmaskActions,
) {
    if (draft.supportsFinalmask() || draft.relayFinalmaskType != RelayFinalmaskTypeOff) {
        RelayFinalmaskFields(
            draft = draft,
            uiState = uiState,
            actions = actions,
            canConfigure = draft.supportsFinalmask(),
        )
    }
}

@Composable
private fun RelayStandardEndpointFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayEndpointActions,
) {
    if (draft.relayKind.supportsStandardRelayEndpointFields()) {
        RelayEndpointFields(draft = draft, uiState = uiState, actions = actions)
    }
}

private fun String.supportsStandardRelayEndpointFields(): Boolean =
    this == RelayKindAnyTls ||
        this == RelayKindVlessReality ||
        this == RelayKindCloudflareTunnel ||
        this == RelayKindHysteria2 ||
        this == RelayKindTuicV5 ||
        this == RelayKindNaiveProxy ||
        this == RelayKindVless || this == RelayKindTrojan || this == RelayKindShadowsocks ||
        this == RelayKindSnell

@Composable
internal fun RelayKindChip(
    selectedKind: String,
    kind: String,
    labelRes: Int,
    onRelayKindChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    RipDpiChip(
        text = stringResource(labelRes),
        selected = selectedKind == kind,
        onClick = { onRelayKindChanged(kind) },
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
internal fun RelayKindChip(
    selectedKind: String,
    kind: String,
    label: String,
    onRelayKindChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    RipDpiChip(
        text = label,
        selected = selectedKind == kind,
        onClick = { onRelayKindChanged(kind) },
        modifier = modifier,
        enabled = enabled,
    )
}
