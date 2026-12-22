package com.poyka.ripdpi.ui.screens.settings.dns

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.EncryptedDnsOdohConfigSourceBundled
import com.poyka.ripdpi.data.dns.EncryptedDnsOdohConfigSourceCustomBytes
import com.poyka.ripdpi.platform.LocalAppClock
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.LegacyOdohConfigSourceCustom
import com.poyka.ripdpi.ui.feature.settings.dns.MillisecondsPerSecond
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverField
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverFields
import com.poyka.ripdpi.ui.feature.settings.dns.hasFreshConfig
import com.poyka.ripdpi.ui.feature.settings.dns.hasSupportedConfigWire
import com.poyka.ripdpi.ui.feature.settings.dns.invalidFields
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

internal class OdohInputState(
    val proxyUrl: DnsInputField,
    val proxyOperator: DnsInputField,
    val targetHost: DnsInputField,
    val targetPath: DnsInputField,
    val targetOperator: DnsInputField,
    val configSource: DnsInputField,
    val configsHex: DnsInputField,
    val retrievedAt: DnsInputField,
    val ttl: DnsInputField,
) {
    val changed: Boolean
        get() =
            listOf(
                proxyUrl,
                proxyOperator,
                targetHost,
                targetPath,
                targetOperator,
                configSource,
                configsHex,
                retrievedAt,
                ttl,
            ).any(DnsInputField::changed)

    fun toFields(): OdohResolverFields =
        OdohResolverFields(
            proxyUrl = proxyUrl.value.trim(),
            proxyOperatorId = proxyOperator.value.trim(),
            targetHost = targetHost.value.trim(),
            targetPath = targetPath.value.trim(),
            targetOperatorId = targetOperator.value.trim(),
            configSource = configSource.value,
            configsHex = configsHex.value.trim(),
            configsRetrievedAtSecs = retrievedAt.value.toLongOrNull() ?: 0,
            configsTtlSecs = ttl.value.toLongOrNull() ?: 0,
        )
}

@Composable
internal fun rememberOdohInputState(dns: DnsUiState): OdohInputState {
    val saved = dns.odoh
    return OdohInputState(
        proxyUrl = rememberDnsInputField(dns, saved.proxyUrl),
        proxyOperator = rememberDnsInputField(dns, saved.proxyOperatorId),
        targetHost = rememberDnsInputField(dns, saved.targetHost),
        targetPath = rememberDnsInputField(dns, saved.targetPath),
        targetOperator = rememberDnsInputField(dns, saved.targetOperatorId),
        configSource =
            rememberDnsInputField(dns, saved.configSource.ifBlank { EncryptedDnsOdohConfigSourceCustomBytes }),
        configsHex = rememberDnsInputField(dns, saved.configsHex),
        retrievedAt = rememberDnsInputField(dns, saved.configsRetrievedAtSecs.positiveText()),
        ttl = rememberDnsInputField(dns, saved.configsTtlSecs.positiveText()),
    )
}

private fun Long.positiveText(): String = takeIf { it > 0 }?.toString().orEmpty()

@StringRes
private fun OdohResolverField.labelRes(): Int =
    when (this) {
        OdohResolverField.ProxyUrl -> R.string.dns_custom_odoh_proxy_url_label
        OdohResolverField.ProxyOperator -> R.string.dns_custom_odoh_proxy_operator_label
        OdohResolverField.TargetHost -> R.string.dns_custom_odoh_target_host_label
        OdohResolverField.TargetPath -> R.string.dns_custom_odoh_target_path_label
        OdohResolverField.TargetOperator -> R.string.dns_custom_odoh_target_operator_label
        OdohResolverField.ConfigSource -> R.string.dns_custom_odoh_source_label
        OdohResolverField.Configs -> R.string.dns_custom_odoh_configs_hex_label
        OdohResolverField.RetrievedAt -> R.string.dns_custom_odoh_retrieved_at_label
        OdohResolverField.Ttl -> R.string.dns_custom_odoh_ttl_label
    }

@Composable
@Suppress("LongMethod")
internal fun OdohDnsEditor(
    input: OdohInputState,
    current: OdohResolverFields,
    protocolChanged: Boolean,
    currentBootstrapIps: List<String>,
    bootstrapInput: String,
    onBootstrapInputChange: (String) -> Unit,
    bootstrapIpsValid: Boolean,
    onSave: (OdohResolverFields) -> Unit,
) {
    val nowSecs = LocalAppClock.current.wallMillis() / MillisecondsPerSecond
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val spacing = RipDpiThemeTokens.spacing
    val candidate = input.toFields()
    val invalidFields = candidate.invalidFields(nowSecs)
    val sameOperators =
        candidate.proxyOperatorId.isNotBlank() &&
            candidate.proxyOperatorId.equals(candidate.targetOperatorId, ignoreCase = true)
    val canSave =
        invalidFields.isEmpty() && bootstrapIpsValid &&
            (protocolChanged || candidate != current || parseBootstrapIps(bootstrapInput) != currentBootstrapIps)

    Text(stringResource(R.string.dns_custom_odoh_title), style = type.bodyEmphasis, color = colors.foreground)
    OdohTextField(
        input.proxyUrl,
        R.string.dns_custom_odoh_proxy_url_label,
        RipDpiTestTags.DnsOdohProxyUrl,
        KeyboardType.Uri,
    )
    OdohTextField(
        input.proxyOperator,
        R.string.dns_custom_odoh_proxy_operator_label,
        RipDpiTestTags.DnsOdohProxyOperator,
    )
    OdohTextField(input.targetHost, R.string.dns_custom_odoh_target_host_label, RipDpiTestTags.DnsOdohTargetHost)
    OdohTextField(input.targetPath, R.string.dns_custom_odoh_target_path_label, RipDpiTestTags.DnsOdohTargetPath)
    OdohTextField(
        input.targetOperator,
        R.string.dns_custom_odoh_target_operator_label,
        RipDpiTestTags.DnsOdohTargetOperator,
        errorText = stringResource(R.string.dns_custom_odoh_operators_same).takeIf { sameOperators },
    )

    Text(stringResource(R.string.dns_custom_odoh_source_label), style = type.bodyEmphasis, color = colors.foreground)
    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        DnsOptionCard(
            icon = RipDpiIcons.Lock,
            title = stringResource(R.string.dns_custom_odoh_source_custom),
            body = stringResource(R.string.dns_custom_odoh_source_custom_body),
            selected =
                input.configSource.value == EncryptedDnsOdohConfigSourceCustomBytes ||
                    input.configSource.value == LegacyOdohConfigSourceCustom,
            badges = emptyList(),
            onClick = { input.configSource.update(EncryptedDnsOdohConfigSourceCustomBytes) },
        )
        DnsOptionCard(
            icon = RipDpiIcons.Lock,
            title = stringResource(R.string.dns_custom_odoh_source_bundled),
            body = stringResource(R.string.dns_custom_odoh_source_bundled_body),
            selected = input.configSource.value == EncryptedDnsOdohConfigSourceBundled,
            badges = emptyList(),
            onClick = { input.configSource.update(EncryptedDnsOdohConfigSourceBundled) },
        )
    }
    OdohTextField(input.configsHex, R.string.dns_custom_odoh_configs_hex_label, RipDpiTestTags.DnsOdohConfigsHex)
    if (input.configsHex.value.isNotBlank() && !candidate.hasSupportedConfigWire()) {
        Text(stringResource(R.string.dns_custom_odoh_config_invalid), style = type.caption, color = colors.destructive)
    }
    OdohTextField(
        input.retrievedAt,
        R.string.dns_custom_odoh_retrieved_at_label,
        RipDpiTestTags.DnsOdohRetrievedAt,
        KeyboardType.Number,
    )
    OdohTextField(input.ttl, R.string.dns_custom_odoh_ttl_label, RipDpiTestTags.DnsOdohTtl, KeyboardType.Number)
    if (candidate.configsRetrievedAtSecs > 0 && candidate.configsTtlSecs > 0 && !candidate.hasFreshConfig(nowSecs)) {
        Text(stringResource(R.string.dns_custom_odoh_config_expired), style = type.caption, color = colors.destructive)
    }
    OdohTextField(
        bootstrapInput,
        onBootstrapInputChange,
        R.string.dns_custom_bootstrap_label,
        RipDpiTestTags.DnsCustomBootstrap,
    )
    RipDpiButton(
        text = stringResource(R.string.config_save),
        onClick = { onSave(candidate) },
        enabled = canSave,
        modifier = Modifier.fillMaxWidth().ripDpiTestTag(RipDpiTestTags.DnsCustomSave),
    )
    DnsSaveRequirements(
        invalidFields.map { it.labelRes() } +
            listOfNotNull(R.string.dns_custom_bootstrap_label.takeUnless { bootstrapIpsValid }),
    )
}

@Composable
private fun OdohTextField(
    field: DnsInputField,
    @StringRes label: Int,
    testTag: String,
    keyboardType: KeyboardType = KeyboardType.Ascii,
    errorText: String? = null,
) = OdohTextField(field.value, field::update, label, testTag, keyboardType, errorText)

@Composable
private fun OdohTextField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes label: Int,
    testTag: String,
    keyboardType: KeyboardType = KeyboardType.Ascii,
    errorText: String? = null,
) {
    RipDpiTextField(
        value = value,
        onValueChange = onValueChange,
        decoration = RipDpiTextFieldDecoration(testTag = testTag, label = stringResource(label), errorText = errorText),
        behavior =
            RipDpiTextFieldBehavior(
                keyboardOptions =
                    androidx.compose.foundation.text
                        .KeyboardOptions(keyboardType = keyboardType),
            ),
    )
}
