package com.poyka.ripdpi.ui.screens.settings.dns

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolOdoh
import com.poyka.ripdpi.data.dns.normalizeDnsBootstrapIps
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.locale.endpointLabel
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.relay.RelayHostField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPortField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPortRange
import com.poyka.ripdpi.ui.feature.connection.relay.RelayUrlField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverFields
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import java.net.URI

@Composable
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
internal fun CustomEncryptedDnsSection(
    uiState: SettingsUiState,
    odohInput: OdohInputState,
    protocolChanged: Boolean = false,
    dohUrl: String,
    onDohUrlChange: (String) -> Unit,
    dotHost: String,
    onDotHostChange: (String) -> Unit,
    dnscryptHost: String,
    onDnscryptHostChange: (String) -> Unit,
    portInput: String,
    onPortInputChange: (String) -> Unit,
    tlsServerNameInput: String,
    onTlsServerNameChange: (String) -> Unit,
    bootstrapInput: String,
    onBootstrapInputChange: (String) -> Unit,
    dnscryptProviderInput: String,
    onDnscryptProviderChange: (String) -> Unit,
    dnscryptPublicKeyInput: String,
    onDnscryptPublicKeyChange: (String) -> Unit,
    customDohValid: Boolean,
    customDohDirty: Boolean,
    customDotValid: Boolean,
    customDotDirty: Boolean,
    customDnsCryptValid: Boolean,
    customDnsCryptDirty: Boolean,
    dnscryptPublicKeyValid: Boolean,
    bootstrapIpsValid: Boolean,
    onSaveCustomDoh: () -> Unit,
    onSaveCustomDot: () -> Unit,
    onSaveCustomDnsCrypt: () -> Unit,
    onSaveCustomOdoh: (OdohResolverFields) -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    when (uiState.dns.encryptedDnsProtocol) {
        EncryptedDnsProtocolOdoh -> {
            OdohDnsEditor(
                input = odohInput,
                current = uiState.dns.odoh,
                protocolChanged = protocolChanged,
                currentBootstrapIps = uiState.dns.encryptedDnsBootstrapIps,
                bootstrapInput = bootstrapInput,
                onBootstrapInputChange = onBootstrapInputChange,
                bootstrapIpsValid = bootstrapIpsValid,
                onSave = onSaveCustomOdoh,
            )
        }

        EncryptedDnsProtocolDot, EncryptedDnsProtocolDoq -> {
            val doqUnavailable =
                uiState.dns.encryptedDnsProtocol == EncryptedDnsProtocolDoq &&
                    (
                        uiState.selectedMode != Mode.Proxy ||
                            (uiState.serviceStatus != AppStatus.Halted && uiState.activeMode != Mode.Proxy)
                    )
            Text(
                text =
                    stringResource(
                        if (uiState.dns.encryptedDnsProtocol ==
                            EncryptedDnsProtocolDoq
                        ) {
                            R.string.dns_custom_doq_title
                        } else {
                            R.string.dns_custom_dot_title
                        },
                    ),
                style = type.bodyEmphasis,
                color = colors.foreground,
            )
            CommonEndpointFields(
                host = dotHost,
                onHostChange = onDotHostChange,
                portInput = portInput,
                onPortInputChange = onPortInputChange,
                bootstrapInput = bootstrapInput,
                onBootstrapInputChange = onBootstrapInputChange,
                hostLabel = stringResource(R.string.dns_custom_host_label),
                bootstrapError =
                    if (bootstrapInput.isNotBlank() && !bootstrapIpsValid) {
                        stringResource(R.string.dns_custom_bootstrap_error)
                    } else {
                        null
                    },
            )
            RipDpiTextField(
                value = tlsServerNameInput,
                onValueChange = onTlsServerNameChange,
                decoration =
                    RipDpiTextFieldDecoration(
                        testTag = RipDpiTestTags.DnsCustomTlsServerName,
                        label = stringResource(R.string.dns_custom_tls_server_name_label),
                        placeholder = stringResource(R.string.dns_placeholder_resolver_example),
                        helperText = stringResource(R.string.dns_custom_dot_tls_helper),
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                        onKeyboardAction =
                            KeyboardActionHandler {
                                if (customDotValid && customDotDirty && !doqUnavailable) {
                                    onSaveCustomDot()
                                }
                            },
                    ),
            )
            RipDpiButton(
                text = stringResource(R.string.config_save),
                onClick = onSaveCustomDot,
                enabled = customDotValid && customDotDirty && !doqUnavailable,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.DnsCustomSave),
            )
            if (doqUnavailable) {
                Text(
                    text = stringResource(R.string.dns_custom_doq_unavailable),
                    style = type.caption,
                    color = colors.mutedForeground,
                )
            } else {
                DnsSaveRequirements(
                    invalidEndpointFields(dotHost, portInput) +
                        listOfNotNull(
                            R.string.dns_custom_bootstrap_label.takeUnless { bootstrapIpsValid },
                            R.string.dns_custom_tls_server_name_label.takeIf { tlsServerNameInput.isBlank() },
                        ),
                )
            }
        }

        EncryptedDnsProtocolDnsCrypt -> {
            Text(
                text = stringResource(R.string.dns_custom_dnscrypt_title),
                style = type.bodyEmphasis,
                color = colors.foreground,
            )
            CommonEndpointFields(
                host = dnscryptHost,
                onHostChange = onDnscryptHostChange,
                portInput = portInput,
                onPortInputChange = onPortInputChange,
                bootstrapInput = bootstrapInput,
                onBootstrapInputChange = onBootstrapInputChange,
                hostLabel = stringResource(R.string.dns_custom_host_label),
                bootstrapError =
                    if (bootstrapInput.isNotBlank() && !bootstrapIpsValid) {
                        stringResource(R.string.dns_custom_bootstrap_error)
                    } else {
                        null
                    },
            )
            RipDpiTextField(
                value = dnscryptProviderInput,
                onValueChange = onDnscryptProviderChange,
                decoration =
                    RipDpiTextFieldDecoration(
                        testTag = RipDpiTestTags.DnsCustomDnsCryptProvider,
                        label = stringResource(R.string.dns_custom_dnscrypt_provider_label),
                        placeholder = stringResource(R.string.dns_placeholder_dnscrypt_cert),
                        helperText = stringResource(R.string.dns_custom_dnscrypt_provider_helper),
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                            ),
                    ),
            )
            RipDpiTextField(
                value = dnscryptPublicKeyInput,
                onValueChange = onDnscryptPublicKeyChange,
                decoration =
                    RipDpiTextFieldDecoration(
                        testTag = RipDpiTestTags.DnsCustomDnsCryptPublicKey,
                        label = stringResource(R.string.dns_custom_dnscrypt_public_key_label),
                        placeholder = stringResource(R.string.dns_placeholder_public_key),
                        helperText = stringResource(R.string.dns_custom_dnscrypt_public_key_helper),
                        errorText =
                            if (dnscryptPublicKeyInput.isNotBlank() && !dnscryptPublicKeyValid) {
                                stringResource(R.string.dns_custom_dnscrypt_public_key_error)
                            } else {
                                null
                            },
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                        onKeyboardAction =
                            KeyboardActionHandler {
                                if (customDnsCryptValid && customDnsCryptDirty) {
                                    onSaveCustomDnsCrypt()
                                }
                            },
                    ),
            )
            RipDpiButton(
                text = stringResource(R.string.config_save),
                onClick = onSaveCustomDnsCrypt,
                enabled = customDnsCryptValid && customDnsCryptDirty,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.DnsCustomSave),
            )
            DnsSaveRequirements(
                invalidEndpointFields(dnscryptHost, portInput) +
                    listOfNotNull(
                        R.string.dns_custom_bootstrap_label.takeUnless { bootstrapIpsValid },
                        R.string.dns_custom_dnscrypt_provider_label.takeIf { dnscryptProviderInput.isBlank() },
                        R.string.dns_custom_dnscrypt_public_key_label.takeUnless { dnscryptPublicKeyValid },
                    ),
            )
        }

        else -> {
            Text(
                text = stringResource(R.string.dns_custom_doh_title),
                style = type.bodyEmphasis,
                color = colors.foreground,
            )
            Text(
                text = stringResource(R.string.dns_custom_doh_body),
                style = type.body,
                color = colors.mutedForeground,
            )
            RelayUrlField(
                field =
                    RelayValueField(
                        label = stringResource(R.string.dns_custom_doh_url_label),
                        placeholder = stringResource(R.string.dns_placeholder_doh_url),
                        helperText = stringResource(R.string.dns_custom_doh_url_helper),
                        errorText =
                            stringResource(R.string.dns_custom_doh_url_error).takeIf {
                                dohUrl.isNotBlank() && !isValidHttpsUrl(dohUrl.trim())
                            },
                        testTag = RipDpiTestTags.DnsCustomDohUrl,
                    ),
                value = dohUrl,
                onValueChange = onDohUrlChange,
            )
            RipDpiTextField(
                value = bootstrapInput,
                onValueChange = onBootstrapInputChange,
                decoration =
                    RipDpiTextFieldDecoration(
                        testTag = RipDpiTestTags.DnsCustomBootstrap,
                        label = stringResource(R.string.dns_custom_bootstrap_label),
                        placeholder = stringResource(R.string.dns_placeholder_bootstrap_ips),
                        helperText = stringResource(R.string.dns_custom_bootstrap_helper),
                        errorText =
                            if (bootstrapInput.isNotBlank() && !bootstrapIpsValid) {
                                stringResource(R.string.dns_custom_bootstrap_error)
                            } else {
                                null
                            },
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                        onKeyboardAction =
                            KeyboardActionHandler {
                                if (customDohValid && customDohDirty) {
                                    onSaveCustomDoh()
                                }
                            },
                    ),
            )
            RipDpiButton(
                text = stringResource(R.string.config_save),
                onClick = onSaveCustomDoh,
                enabled = customDohValid && customDohDirty,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.DnsCustomSave),
            )
            DnsSaveRequirements(
                listOfNotNull(
                    R.string.dns_custom_doh_url_label.takeUnless { isValidHttpsUrl(dohUrl.trim()) },
                    R.string.dns_custom_bootstrap_label.takeUnless { bootstrapIpsValid },
                ),
            )
        }
    }
}

@Composable
internal fun DnsSaveRequirements(labels: List<Int>) {
    if (labels.isEmpty()) return
    val names = labels.map { stringResource(it) }
    Text(
        text = stringResource(R.string.dns_custom_save_requirements_hint, names.joinToString()),
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.mutedForeground,
        modifier = Modifier.ripDpiTestTag(RipDpiTestTags.DnsSaveRequirements),
    )
}

private fun invalidEndpointFields(
    host: String,
    portInput: String,
): List<Int> =
    listOfNotNull(
        R.string.dns_custom_host_label.takeIf { host.isBlank() },
        R.string.dns_custom_port_label.takeUnless { portInput.toIntOrNull() in RelayPortRange },
    )

@Composable
internal fun CommonEndpointFields(
    host: String,
    onHostChange: (String) -> Unit,
    portInput: String,
    onPortInputChange: (String) -> Unit,
    bootstrapInput: String,
    onBootstrapInputChange: (String) -> Unit,
    hostLabel: String,
    bootstrapError: String?,
) {
    val spacing = RipDpiThemeTokens.spacing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
        verticalAlignment = androidx.compose.ui.Alignment.Top,
    ) {
        RelayHostField(
            field =
                RelayValueField(
                    label = hostLabel,
                    placeholder = stringResource(R.string.dns_placeholder_resolver_example),
                    testTag = RipDpiTestTags.DnsCustomHost,
                ),
            value = host,
            onValueChange = onHostChange,
            modifier = Modifier.weight(1f),
        )
        RelayPortField(
            field =
                RelayValueField(
                    label = stringResource(R.string.dns_custom_port_label),
                    testTag = RipDpiTestTags.DnsCustomPort,
                ),
            value = portInput,
            onValueChange = onPortInputChange,
            modifier = Modifier.weight(dnsPortWeightFraction),
        )
    }
    RipDpiTextField(
        value = bootstrapInput,
        onValueChange = onBootstrapInputChange,
        decoration =
            RipDpiTextFieldDecoration(
                testTag = RipDpiTestTags.DnsCustomBootstrap,
                label = stringResource(R.string.dns_custom_bootstrap_label),
                placeholder = stringResource(R.string.dns_placeholder_bootstrap_ips),
                helperText = stringResource(R.string.dns_custom_bootstrap_helper),
                errorText = bootstrapError,
            ),
        behavior =
            RipDpiTextFieldBehavior(
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                    ),
            ),
    )
}

internal fun parseBootstrapIps(value: String): List<String> = normalizeDnsBootstrapIps(listOf(value))

internal fun activeEndpointSummary(uiState: SettingsUiState): String =
    when {
        uiState.dns.dnsMode != com.poyka.ripdpi.data.dns.DnsModeEncrypted -> {
            uiState.dns.dnsIp
        }

        uiState.dns.encryptedDnsProtocol == com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh -> {
            uiState.dns.encryptedDnsDohUrl.ifBlank {
                endpointLabel(uiState.dns.encryptedDnsHost, uiState.dns.encryptedDnsPort)
            }
        }

        uiState.dns.encryptedDnsProtocol == EncryptedDnsProtocolOdoh -> {
            uiState.dns.odoh.proxyUrl.ifBlank {
                endpointLabel(uiState.dns.encryptedDnsHost, uiState.dns.encryptedDnsPort)
            }
        }

        else -> {
            endpointLabel(uiState.dns.encryptedDnsHost, uiState.dns.encryptedDnsPort)
        }
    }

internal fun formatBootstrapPreview(values: List<String>): String =
    when {
        values.isEmpty() -> ""
        values.size <= 2 -> values.joinToString(" · ")
        else -> values.take(2).joinToString(" · ") + " · +${values.size - 2}"
    }

internal fun isValidHttpsUrl(value: String): Boolean =
    runCatching {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }.getOrDefault(false)
