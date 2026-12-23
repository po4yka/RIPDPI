package com.poyka.ripdpi.ui.screens.connection.mode

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindTuicV5
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.inputs.RipDpiSwitch
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.components.navigation.SettingsCategoryHeader
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayCredentials
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayLocalSocksPort
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayProfileId
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayUdp
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.RelayCredentialFieldKeys
import com.poyka.ripdpi.ui.feature.connection.RelayPresetUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayChipOption
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPortField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.feature.connection.relay.relayProtocolSections
import com.poyka.ripdpi.ui.screens.connection.editors.RelayAdvancedSection
import com.poyka.ripdpi.ui.screens.connection.relay.RelayAdvancedErrorKeys
import com.poyka.ripdpi.ui.screens.connection.relay.RelayChainActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayEndpointActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayFinalmaskActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayHysteriaActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayKindAdvancedFields
import com.poyka.ripdpi.ui.screens.connection.relay.RelayKindChip
import com.poyka.ripdpi.ui.screens.connection.relay.RelayKindFieldActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayKindFields
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMasqueActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMiscKindActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayTuicActions
import com.poyka.ripdpi.ui.screens.connection.relay.RelayVlessActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone

@Composable
internal fun ModeEditorRelaySection(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: ModeEditorActions,
) {
    val spacing = RipDpiThemeTokens.spacing

    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = stringResource(R.string.config_relay_section))
        RipDpiCard {
            ModeEditorRelayHeader(draft = draft, actions = actions)
            // The ID only matters with the relay on; a taken ID still shows so its error is never hidden.
            if (draft.relayEnabled || uiState.validationErrors[ConnectionFieldRelayProfileId] != null) {
                ModeEditorRelayProfileIdField(draft = draft, uiState = uiState, actions = actions)
            }
            if (draft.relayEnabled) {
                ModeEditorRelayEnabledFields(draft = draft, uiState = uiState, actions = actions)
            }
        }
    }
}

@Composable
private fun ModeEditorRelayHeader(
    draft: ConnectionDraft,
    actions: ModeEditorActions,
) {
    val colors = RipDpiThemeTokens.colors

    Text(
        text = stringResource(R.string.config_relay_title),
        style = RipDpiThemeTokens.type.bodyEmphasis,
        color = colors.foreground,
    )
    Text(
        text = stringResource(R.string.config_relay_body),
        style = RipDpiThemeTokens.type.body,
        color = colors.mutedForeground,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.config_relay_enable),
            style = RipDpiThemeTokens.type.body,
            color = colors.foreground,
            modifier = Modifier.weight(1f),
        )
        RipDpiSwitch(
            testTag = RipDpiTestTags.ModeEditorRelayEnabled,
            checked = draft.relayEnabled,
            onCheckedChange = actions.onRelayEnabledChanged,
            accessibilityLabel = stringResource(R.string.config_relay_enable),
        )
    }
}

@Composable
private fun ModeEditorRelayEnabledFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: ModeEditorActions,
) {
    uiState.relayPresetSuggestion?.let { suggestion ->
        WarningBanner(
            title = suggestion.title,
            message = suggestion.reason,
            tone = WarningBannerTone.Info,
        )
    }
    ModeEditorRelayPresetChips(uiState = uiState, draft = draft, actions = actions)
    ModeEditorRelayKindChips(draft = draft, actions = actions)
    if (draft.relayKind == RelayKindGoogleAppsScript && draft.mode != Mode.Proxy) {
        WarningBanner(
            title = stringResource(R.string.config_relay_apps_script_proxy_only_title),
            message = stringResource(R.string.config_relay_apps_script_proxy_only_body),
            tone = WarningBannerTone.Warning,
        )
    }
    val errorFields = uiState.validationErrors.keys
    if (ConnectionFieldRelayCredentials in errorFields && errorFields.none { it in RelayCredentialFieldKeys }) {
        WarningBanner(
            title = stringResource(R.string.config_relay_credentials_title),
            message = stringResource(R.string.config_relay_credentials_body),
            tone = WarningBannerTone.Warning,
        )
    }
    val kindActions = relayKindFieldActions(actions)
    RelayKindFields(draft = draft, uiState = uiState, actions = kindActions)
    RelayAdvancedSection(hasError = errorFields.any { it in RelayAdvancedErrorKeys }) {
        RelayKindAdvancedFields(draft = draft, uiState = uiState, actions = kindActions)
        ModeEditorRelayUdpToggle(
            draft = draft,
            errorKey = uiState.validationErrors[ConnectionFieldRelayUdp],
            actions = actions,
        )
        ModeEditorRelayLocalPortField(draft = draft, uiState = uiState, actions = actions)
    }
}

@Composable
private fun ModeEditorRelayProfileIdField(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: ModeEditorActions,
) {
    RipDpiTextField(
        value = draft.relayProfileId,
        onValueChange = actions.onRelayProfileIdChanged,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.config_relay_profile_id),
                helperText = stringResource(R.string.config_relay_profile_id_helper),
                errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayProfileId]),
                testTag = RipDpiTestTags.ModeEditorRelayProfileId,
            ),
        behavior = RipDpiTextFieldBehavior(readOnly = draft.editingRelayProfileId.isNotBlank()),
    )
}

@Composable
private fun ModeEditorRelayPresetChips(
    uiState: ConnectionUiState,
    draft: ConnectionDraft,
    actions: ModeEditorActions,
) {
    if (uiState.relayPresets.isEmpty()) {
        return
    }

    RelayChipSection(
        sectionKey = "recommended",
        title = stringResource(R.string.config_relay_protocol_section_recommended),
        chips = uiState.relayPresets.toRelayPresetChips(),
        selectedKind = draft.relayPresetId,
        onRelayKindChanged = actions.onRelayPresetSelected,
        enabled = draft.editingRelayProfileId.isBlank(),
    )
}

@Composable
private fun ModeEditorRelayKindChips(
    draft: ConnectionDraft,
    actions: ModeEditorActions,
) {
    val proxyOnly = draft.mode != Mode.Proxy
    relayProtocolSections().forEach { section ->
        RelayChipSection(
            sectionKey = section.key,
            title = stringResource(section.titleRes),
            chips = section.chips,
            selectedKind = draft.relayKind,
            onRelayKindChanged = actions.onRelayKindChanged,
            enabled = draft.editingRelayProfileId.isBlank(),
            disabledKinds = if (proxyOnly) setOf(RelayKindGoogleAppsScript) else emptySet(),
        )
        if (proxyOnly && draft.relayKind != RelayKindGoogleAppsScript && section.key == "tls-transports") {
            Text(
                text = stringResource(R.string.config_relay_apps_script_proxy_only_title),
                style = RipDpiThemeTokens.type.caption,
                color = RipDpiThemeTokens.colors.mutedForeground,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelayChipSection(
    sectionKey: String,
    title: String,
    chips: List<RelayChipOption>,
    selectedKind: String,
    onRelayKindChanged: (String) -> Unit,
    enabled: Boolean,
    disabledKinds: Set<String> = emptySet(),
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing

    Column(
        modifier = Modifier.fillMaxWidth().ripDpiTestTag(RipDpiTestTags.modeEditorRelaySection(sectionKey)),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(
            text = title,
            style = RipDpiThemeTokens.type.caption,
            color = colors.mutedForeground,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            chips.forEach { chip ->
                RelayChipOption(
                    chip = chip,
                    selectedKind = selectedKind,
                    onRelayKindChanged = onRelayKindChanged,
                    enabled = enabled && chip.kind !in disabledKinds,
                )
            }
        }
    }
}

@Composable
private fun RelayChipOption(
    chip: RelayChipOption,
    selectedKind: String,
    onRelayKindChanged: (String) -> Unit,
    enabled: Boolean,
) {
    val chipModifier =
        Modifier
            .ripDpiTestTag(RipDpiTestTags.modeEditorRelayChip(chip.kind))
    if (chip.labelRes != null) {
        RelayKindChip(
            selectedKind = selectedKind,
            kind = chip.kind,
            labelRes = chip.labelRes,
            onRelayKindChanged = onRelayKindChanged,
            modifier = chipModifier,
            enabled = enabled,
        )
    } else {
        RelayKindChip(
            selectedKind = selectedKind,
            kind = chip.kind,
            label = chip.label.orEmpty(),
            onRelayKindChanged = onRelayKindChanged,
            modifier = chipModifier,
            enabled = enabled,
        )
    }
}

private fun List<RelayPresetUiState>.toRelayPresetChips(): List<RelayChipOption> =
    map { preset -> RelayChipOption(kind = preset.id, label = preset.title) }

@Composable
private fun ModeEditorRelayUdpToggle(
    draft: ConnectionDraft,
    errorKey: String?,
    actions: ModeEditorActions,
) {
    if (
        errorKey != null ||
        draft.relayKind in setOf(RelayKindAnyTls, RelayKindHysteria2, RelayKindMasque, RelayKindTuicV5)
    ) {
        RipDpiSwitch(
            checked = draft.relayUdpEnabled,
            onCheckedChange = actions.onRelayUdpEnabledChanged,
            label = stringResource(R.string.config_relay_udp),
            errorText = validationMessage(errorKey),
        )
    }
}

@Composable
private fun ModeEditorRelayLocalPortField(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: ModeEditorActions,
) {
    RelayPortField(
        field =
            RelayValueField(
                label = stringResource(R.string.config_relay_local_port),
                helperText = stringResource(R.string.config_relay_local_port_helper),
                errorText = validationMessage(uiState.validationErrors[ConnectionFieldRelayLocalSocksPort]),
            ),
        value = draft.relayLocalSocksPort,
        onValueChange = actions.onRelayLocalSocksPortChanged,
    )
}

private fun relayKindFieldActions(actions: ModeEditorActions): RelayKindFieldActions =
    RelayKindFieldActions(
        endpoint =
            RelayEndpointActions(
                onRelayServerChanged = actions.onRelayServerChanged,
                onRelayServerPortChanged = actions.onRelayServerPortChanged,
                onRelayServerNameChanged = actions.onRelayServerNameChanged,
            ),
        vless =
            RelayVlessActions(
                onRelayRealityPublicKeyChanged = actions.onRelayRealityPublicKeyChanged,
                onRelayRealityShortIdChanged = actions.onRelayRealityShortIdChanged,
                onRelayVlessTransportChanged = actions.onRelayVlessTransportChanged,
                onRelayVlessFlowChanged = actions.onRelayVlessFlowChanged,
                onRelayXhttpPathChanged = actions.onRelayXhttpPathChanged,
                onRelayXhttpHostChanged = actions.onRelayXhttpHostChanged,
                onRelayXhttpModeChanged = actions.onRelayXhttpModeChanged,
                onRelayCloudflareTunnelModeChanged = actions.onRelayCloudflareTunnelModeChanged,
                onRelayCloudflarePublishLocalOriginUrlChanged = actions.onRelayCloudflarePublishLocalOriginUrlChanged,
                onRelayCloudflareCredentialsRefChanged = actions.onRelayCloudflareCredentialsRefChanged,
                onRelayCloudflareTunnelTokenChanged = actions.onRelayCloudflareTunnelTokenChanged,
                onRelayCloudflareTunnelCredentialsJsonChanged = actions.onRelayCloudflareTunnelCredentialsJsonChanged,
                onRelayVlessUuidChanged = actions.onRelayVlessUuidChanged,
            ),
        onAnyTlsPasswordChanged = actions.onRelayAnyTlsPasswordChanged,
        hysteria =
            RelayHysteriaActions(
                onRelayHysteriaPasswordChanged = actions.onRelayHysteriaPasswordChanged,
                onRelayHysteriaSalamanderKeyChanged = actions.onRelayHysteriaSalamanderKeyChanged,
            ),
        chain =
            RelayChainActions(
                onRelayChainHopProfileIdChanged = actions.onRelayChainHopProfileIdChanged,
                onRelayChainHopAdded = actions.onRelayChainHopAdded,
                onRelayChainHopRemoved = actions.onRelayChainHopRemoved,
                onRelayChainHopMoved = actions.onRelayChainHopMoved,
            ),
        masque =
            RelayMasqueActions(
                onRelayMasqueUrlChanged = actions.onRelayMasqueUrlChanged,
                onRelayMasqueRootCertificatePemChanged = actions.onRelayMasqueRootCertificatePemChanged,
                onRelayMasqueAuthModeChanged = actions.onRelayMasqueAuthModeChanged,
                onRelayMasqueAuthTokenChanged = actions.onRelayMasqueAuthTokenChanged,
                onRelayMasqueClientCertificateChainPemChanged = actions.onRelayMasqueClientCertificateChainPemChanged,
                onRelayMasqueClientPrivateKeyPemChanged = actions.onRelayMasqueClientPrivateKeyPemChanged,
                onRelayMasqueUseHttp2FallbackChanged = actions.onRelayMasqueUseHttp2FallbackChanged,
                onRelayMasqueImportCertificateChainClicked = actions.onRelayMasqueImportCertificateChainClicked,
                onRelayMasqueImportPrivateKeyClicked = actions.onRelayMasqueImportPrivateKeyClicked,
                onRelayMasqueImportPkcs12Clicked = actions.onRelayMasqueImportPkcs12Clicked,
            ),
        tuic =
            RelayTuicActions(
                onRelayTuicUuidChanged = actions.onRelayTuicUuidChanged,
                onRelayTuicPasswordChanged = actions.onRelayTuicPasswordChanged,
                onRelayTuicCongestionControlChanged = actions.onRelayTuicCongestionControlChanged,
                onRelayTuicRootCertificatePemChanged = actions.onRelayTuicRootCertificatePemChanged,
                onRelayTuicAlpnChanged = actions.onRelayTuicAlpnChanged,
            ),
        misc =
            RelayMiscKindActions(
                onRelayShadowTlsPasswordChanged = actions.onRelayShadowTlsPasswordChanged,
                onRelayShadowTlsInnerProfileIdChanged = actions.onRelayShadowTlsInnerProfileIdChanged,
                onRelayNaiveUsernameChanged = actions.onRelayNaiveUsernameChanged,
                onRelayNaivePasswordChanged = actions.onRelayNaivePasswordChanged,
                onRelayNaivePathChanged = actions.onRelayNaivePathChanged,
                onRelayNaiveExtraHeadersChanged = actions.onRelayNaiveExtraHeadersChanged,
                onRelayNaiveServerPinChanged = actions.onRelayNaiveServerPinChanged,
                onRelayNaiveCheckClicked = actions.onRelayNaiveCheckClicked,
                onRelayNaiveQuicChanged = actions.onRelayNaiveQuicChanged,
                onRelayNaiveConcurrencyChanged = actions.onRelayNaiveConcurrencyChanged,
                onRelayPtBridgeLineChanged = actions.onRelayPtBridgeLineChanged,
                onRelayWebTunnelUrlChanged = actions.onRelayWebTunnelUrlChanged,
                onRelaySnowflakeBrokerUrlChanged = actions.onRelaySnowflakeBrokerUrlChanged,
                onRelaySnowflakeFrontDomainChanged = actions.onRelaySnowflakeFrontDomainChanged,
            ),
        additional = actions.additional,
        finalmask = relayFinalmaskActions(actions),
    )

private fun relayFinalmaskActions(actions: ModeEditorActions): RelayFinalmaskActions =
    RelayFinalmaskActions(
        onRelayFinalmaskTypeChanged = actions.onRelayFinalmaskTypeChanged,
        onRelayFinalmaskHeaderHexChanged = actions.onRelayFinalmaskHeaderHexChanged,
        onRelayFinalmaskTrailerHexChanged = actions.onRelayFinalmaskTrailerHexChanged,
        onRelayFinalmaskRandRangeChanged = actions.onRelayFinalmaskRandRangeChanged,
        onRelayFinalmaskSudokuSeedChanged = actions.onRelayFinalmaskSudokuSeedChanged,
        onRelayFinalmaskFragmentPacketsChanged = actions.onRelayFinalmaskFragmentPacketsChanged,
        onRelayFinalmaskFragmentMinBytesChanged = actions.onRelayFinalmaskFragmentMinBytesChanged,
        onRelayFinalmaskFragmentMaxBytesChanged = actions.onRelayFinalmaskFragmentMaxBytesChanged,
    )
