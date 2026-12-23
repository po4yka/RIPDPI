package com.poyka.ripdpi.ui.screens.connection.relay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.relay.SupportedShadowsocksMethods
import com.poyka.ripdpi.data.relay.isSupportedShadowsocksMethod
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdown
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.components.inputs.RipDpiSwitch
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptAuthKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptGoogleIp
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptIds
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptVerifySsl
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayPassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayShadowsocksMethod
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.AppsScriptCaExport
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.VlessUuidField
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun VlessPlainRelayFields(
    draft: ConnectionDraft,
    actions: RelayVlessActions,
    errors: Map<String, String> = emptyMap(),
) {
    // The plain TLS backend supports xHTTP only; the Reality transport selector does not apply.
    VlessUuidField(draft, actions, errors)
}

@Composable
internal fun TrojanRelayFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String> = emptyMap(),
) {
    RelayPasswordField(
        label = stringResource(R.string.config_relay_trojan_password),
        value = draft.relayTrojanPassword,
        onValueChange = actions.onTrojanPasswordChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayPassword]),
    )
}

@Composable
internal fun TrojanAdvancedFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
) {
    RipDpiTextField(
        value = draft.relayTrojanRootCertificatePem,
        onValueChange = actions.onTrojanRootCertificatePemChanged,
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.config_relay_tuic_root_certificate)),
        behavior = RipDpiTextFieldBehavior(singleLine = false),
    )
}

@Composable
internal fun ShadowsocksRelayFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String> = emptyMap(),
) {
    val method = draft.relayShadowsocksMethod.trim().lowercase()
    RipDpiDropdown(
        options = remember { SupportedShadowsocksMethods.map { RipDpiDropdownOption(it, it) }.toImmutableList() },
        selectedValue = method.takeIf(::isSupportedShadowsocksMethod),
        onValueSelected = actions.onShadowsocksMethodChanged,
        label = stringResource(R.string.config_relay_shadowsocks_method),
        // An imported stream cipher has no entry in the list; the field names it until another method is picked.
        placeholder = draft.relayShadowsocksMethod.takeUnless { isSupportedShadowsocksMethod(it) },
        errorText = validationMessage(errors[ConnectionFieldRelayShadowsocksMethod]),
    )
    RelayPasswordField(
        label = stringResource(R.string.config_relay_shadowsocks_password),
        value = draft.relayShadowsocksPassword,
        onValueChange = actions.onShadowsocksPasswordChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayPassword]),
    )
}

@Composable
internal fun AppsScriptRelayFields(
    draft: ConnectionDraft,
    actions: RelayAdditionalKindActions,
    errors: Map<String, String>,
) {
    AppsScriptCaExport()
    RelayPlainField(
        draft.relayAppsScriptScriptIds,
        R.string.config_relay_apps_script_ids,
        actions.onAppsScriptScriptIdsChanged,
        errors[ConnectionFieldRelayAppsScriptIds],
    )
    RelayPlainField(
        draft.relayAppsScriptGoogleIp,
        R.string.config_relay_apps_script_google_ip,
        actions.onAppsScriptGoogleIpChanged,
        errors[ConnectionFieldRelayAppsScriptGoogleIp],
    )
    RelayPlainField(
        draft.relayAppsScriptFrontDomain,
        R.string.config_relay_apps_script_front_domain,
        actions.onAppsScriptFrontDomainChanged,
    )
    RelayPlainField(
        draft.relayAppsScriptSniHosts,
        R.string.config_relay_apps_script_sni_hosts,
        actions.onAppsScriptSniHostsChanged,
    )
    RelayPlainField(
        draft.relayAppsScriptDirectHosts,
        R.string.config_relay_apps_script_direct_hosts,
        actions.onAppsScriptDirectHostsChanged,
    )
    RelayPasswordField(
        label = stringResource(R.string.config_relay_apps_script_auth_key),
        value = draft.relayAppsScriptAuthKey,
        onValueChange = actions.onAppsScriptAuthKeyChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayAppsScriptAuthKey]),
    )
    RipDpiSwitch(
        checked = draft.relayAppsScriptVerifySsl,
        onCheckedChange = actions.onAppsScriptVerifySslChanged,
        label = stringResource(R.string.config_relay_apps_script_verify_ssl),
        errorText = validationMessage(errors[ConnectionFieldRelayAppsScriptVerifySsl]),
        enabled = !draft.relayAppsScriptVerifySsl,
    )
}

@Composable
private fun RelayPlainField(
    value: String,
    labelRes: Int,
    onChanged: (String) -> Unit,
    errorKey: String? = null,
) {
    RipDpiTextField(
        value = value,
        onValueChange = onChanged,
        decoration =
            RipDpiTextFieldDecoration(label = stringResource(labelRes), errorText = validationMessage(errorKey)),
    )
}
