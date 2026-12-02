package com.poyka.ripdpi.ui.screens.settings

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.session.config.ProfileAddressResult
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdown
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.collections.immutable.persistentListOf

internal data class ProfileAddressInput(
    val host: String = "",
    val ip: String = "",
    val port: String = "443",
    val protocol: String = "tls",
)

private val protocolOptions =
    persistentListOf(
        RipDpiDropdownOption("http", "HTTP"),
        RipDpiDropdownOption("tls", "TLS"),
        RipDpiDropdownOption("tcp", "TCP"),
        RipDpiDropdownOption("udp", "UDP"),
        RipDpiDropdownOption("quic", "QUIC"),
    )

@Composable
internal fun ProfileAddressLookupButton(
    uiState: SettingsUiState,
    onLookup: suspend (ProfileAddressInput) -> ProfileAddressResult,
) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.profile_lookup_title)
    RipDpiButton(text = title, onClick = { open = true }, variant = RipDpiButtonVariant.Outline)
    if (open) {
        var input by remember { mutableStateOf(ProfileAddressInput()) }
        var attempt by remember(input, uiState) { mutableIntStateOf(0) }
        var result by remember(input, uiState) { mutableStateOf<ProfileAddressResult?>(null) }
        LaunchedEffect(input, uiState, attempt) {
            if (attempt > 0) result = onLookup(input)
        }
        RipDpiDialog(
            title = title,
            onDismissRequest = { open = false },
            dismissAction = RipDpiDialogAction(stringResource(R.string.action_dismiss), { open = false }),
        ) {
            val focus = LocalFocusManager.current
            ProfileAddressFields(input = input, onChange = { input = it })
            RipDpiButton(
                text = stringResource(R.string.profile_utility_check),
                loading = attempt > 0 && result == null,
                onClick = {
                    focus.clearFocus()
                    result = null
                    attempt++
                },
            )
            result?.let { ProfileAddressAnswer(it) }
        }
    }
}

@Composable
private fun ProfileAddressFields(
    input: ProfileAddressInput,
    onChange: (ProfileAddressInput) -> Unit,
) {
    RipDpiTextField(
        value = input.host,
        onValueChange = { onChange(input.copy(host = it)) },
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.profile_lookup_host)),
    )
    RipDpiTextField(
        value = input.ip,
        onValueChange = { onChange(input.copy(ip = it)) },
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.profile_lookup_ip)),
    )
    RipDpiTextField(
        value = input.port,
        onValueChange = { onChange(input.copy(port = it)) },
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.ripdpi_proxy_port_setting)),
        behavior = RipDpiTextFieldBehavior(keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)),
    )
    RipDpiDropdown(
        options = protocolOptions,
        selectedValue = input.protocol,
        onValueSelected = { onChange(input.copy(protocol = it)) },
        label = stringResource(R.string.diagnostics_resolver_field_protocol),
    )
}

@Composable
private fun ProfileAddressAnswer(result: ProfileAddressResult) {
    val requester = remember { BringIntoViewRequester() }
    var laidOut by remember(result) { mutableStateOf(false) }
    LaunchedEffect(result, laidOut) {
        if (laidOut) requester.bringIntoView()
    }
    val selected = result.groupIndex?.let { stringResource(R.string.profile_lookup_group, it + 1) }
    val reason = stringResource(profileAddressReason(result.reason))
    val excluded = result.excludedGroupIndex?.let { stringResource(R.string.profile_lookup_excluded_group, it + 1) }
    val excludedReason = result.excludedReason?.let { stringResource(profileAddressReason(it)) }
    val outcome =
        if (result.groupIndex == null && result.reason == result.excludedReason) {
            listOf(stringResource(R.string.profile_lookup_no_match))
        } else {
            listOfNotNull(selected, reason, result.rule)
        }
    val lines = outcome + listOfNotNull(excluded, excludedReason, result.excludedRule)
    Text(
        text = lines.joinToString("\n"),
        modifier =
            Modifier
                .bringIntoViewRequester(requester)
                .onGloballyPositioned { laidOut = true }
                .semantics { liveRegion = LiveRegionMode.Polite },
        style = RipDpiThemeTokens.type.body,
        color = RipDpiThemeTokens.colors.foreground,
    )
}

private fun profileAddressReason(reason: String): Int =
    when (reason) {
        "exactHost" -> R.string.profile_lookup_exact
        "domain" -> R.string.profile_lookup_domain
        "subnet" -> R.string.profile_lookup_subnet
        "port" -> R.string.ripdpi_proxy_port_setting
        "protocol" -> R.string.diagnostics_resolver_field_protocol
        "default" -> R.string.profile_lookup_default
        "excludedHost" -> R.string.profile_lookup_excluded_host
        "excludedSubnet" -> R.string.profile_lookup_excluded_subnet
        "noMatch" -> R.string.profile_lookup_no_match
        "ipRequired" -> R.string.profile_lookup_ip_required
        "geoUnavailable" -> R.string.profile_lookup_geo_unavailable
        "geosite" -> R.string.profile_lookup_geosite
        "geoip" -> R.string.profile_lookup_geoip
        "invalidTarget" -> R.string.profile_lookup_invalid_target
        "invalidConfig" -> R.string.profile_lookup_invalid_config
        else -> R.string.profile_lookup_unavailable
    }
