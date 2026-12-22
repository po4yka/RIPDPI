package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayMasqueTcpProtocolHttp2
import com.poyka.ripdpi.data.relay.hysteria2RealmEndpoint
import com.poyka.ripdpi.data.strategy.normalizeImportedTlsFingerprint
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdown
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopInterval
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopPorts
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueTcpProtocol
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayPassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelaySnellUserKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessFingerprint
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayXhttpMaxConnections
import com.poyka.ripdpi.ui.feature.connection.relay.RelayNumberField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayXhttpConnectionsRange
import com.poyka.ripdpi.ui.feature.connection.relay.isSupportedMasqueTcpProtocol
import com.poyka.ripdpi.ui.feature.connection.relay.usesXhttpConnectionLimit
import com.poyka.ripdpi.ui.screens.connection.relay.RelayAdditionalKindActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val AsciiKeyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)

private val FingerprintOptions =
    listOf(
        "chrome" to R.string.settings_option_chrome_stable,
        "chrome_desktop" to R.string.settings_option_chrome_desktop_stable,
        "firefox" to R.string.settings_option_firefox_stable,
        "firefox_ech" to R.string.settings_option_firefox_ech_stable,
        "safari" to R.string.settings_option_safari_stable,
        "edge" to R.string.settings_option_edge_stable,
    )

@Composable
internal fun RelayPinField(
    value: String,
    onValueChange: (String) -> Unit,
    errorText: String?,
    helperText: String = stringResource(R.string.config_relay_server_pin_helper),
    testTag: String? = null,
) {
    RipDpiTextField(
        value = value,
        onValueChange = onValueChange,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.config_relay_naive_server_pin),
                helperText = helperText,
                errorText = errorText,
                testTag = testTag,
            ),
        behavior = RipDpiTextFieldBehavior(keyboardOptions = AsciiKeyboard),
    )
}

@Composable
internal fun HysteriaUnverifiedTlsWarning() {
    Text(
        text = stringResource(R.string.import_profile_confirm_tls_unverified),
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.destructive,
    )
}

@Composable
internal fun HysteriaOptionFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String>,
) {
    RelayPinField(
        value = draft.relayHysteriaPinSha256,
        onValueChange = actions.onHysteriaPinChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayHysteriaPin]),
    )
    RipDpiTextField(
        value = draft.relayHysteriaHopPorts,
        onValueChange = actions.onHysteriaHopPortsChanged,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.config_relay_hysteria_hop_ports),
                placeholder = "20000-30000,443",
                errorText = validationMessage(errors[ConnectionFieldRelayHysteriaHopPorts]),
            ),
        behavior = RipDpiTextFieldBehavior(keyboardOptions = AsciiKeyboard),
    )
    if (draft.relayHysteriaHopPorts.isNotBlank()) {
        RipDpiTextField(
            value = draft.relayHysteriaHopInterval,
            onValueChange = actions.onHysteriaHopIntervalChanged,
            decoration =
                RipDpiTextFieldDecoration(
                    label = stringResource(R.string.config_relay_hysteria_hop_interval),
                    placeholder = "30",
                    helperText = stringResource(R.string.config_relay_hysteria_hop_interval_helper),
                    errorText = validationMessage(errors[ConnectionFieldRelayHysteriaHopInterval]),
                ),
            behavior = RipDpiTextFieldBehavior(keyboardOptions = AsciiKeyboard),
        )
    }
    draft.sourceRelayProfile?.hysteriaRealm?.let { realm ->
        val endpoint = hysteria2RealmEndpoint(realm.serverUrl)?.let { (host, port) -> "$host:$port" }
        RipDpiTextField(
            value = listOfNotNull(realm.realmId, endpoint).joinToString(" · "),
            onValueChange = {},
            decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.config_relay_hysteria_realm)),
            behavior = RipDpiTextFieldBehavior(readOnly = true),
        )
    }
}

@Composable
internal fun VlessOptionFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String>,
) {
    val saved = draft.relayVlessFingerprint
    val appDefault = stringResource(R.string.config_relay_fingerprint_app_default)
    val labels = FingerprintOptions.map { (alias, label) -> RipDpiDropdownOption(alias, stringResource(label)) }
    RipDpiDropdown(
        options =
            remember(appDefault, labels) {
                (listOf(RipDpiDropdownOption("", appDefault)) + labels).toImmutableList()
            },
        selectedValue =
            if (saved.isBlank()) "" else normalizeImportedTlsFingerprint(saved)?.removeSuffix("_stable"),
        onValueSelected = actions.onVlessFingerprintChanged,
        label = stringResource(R.string.status_generated_tls_fingerprint),
        placeholder = saved.ifBlank { null },
        errorText = validationMessage(errors[ConnectionFieldRelayVlessFingerprint]),
    )
    if (draft.usesXhttpConnectionLimit()) {
        RelayNumberField(
            field =
                RelayValueField(
                    label = stringResource(R.string.config_relay_xhttp_max_connections),
                    errorText = validationMessage(errors[ConnectionFieldRelayXhttpMaxConnections]),
                ),
            value = draft.relayXhttpMaxConnections,
            onValueChange = actions.onXhttpMaxConnectionsChanged,
            range = RelayXhttpConnectionsRange,
        )
    }
}

@Composable
internal fun MasqueTcpProtocolField(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String>,
) {
    if (isSupportedMasqueTcpProtocol(draft.relayMasqueTcpProtocol)) return
    RipDpiDropdown(
        options = remember { persistentListOf(RipDpiDropdownOption(RelayMasqueTcpProtocolHttp2, "HTTP/2")) },
        selectedValue = null,
        onValueSelected = actions.onMasqueTcpProtocolChanged,
        label = stringResource(R.string.config_relay_masque_tcp_protocol),
        placeholder = draft.relayMasqueTcpProtocol.uppercase(),
        errorText =
            validationMessage(errors[ConnectionFieldRelayMasqueTcpProtocol])
                ?: stringResource(R.string.config_error_unsupported),
    )
}

@Composable
internal fun SnellRelayFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String>,
) {
    RelayPasswordField(
        label = stringResource(R.string.config_relay_snell_psk),
        value = draft.relaySnellPsk,
        onValueChange = actions.onSnellPskChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayPassword]),
    )
    RelayPasswordField(
        label = stringResource(R.string.config_relay_snell_user_key),
        value = draft.relaySnellUserKey,
        onValueChange = actions.onSnellUserKeyChanged,
        errorText = validationMessage(errors[ConnectionFieldRelaySnellUserKey]),
    )
}
