package com.poyka.ripdpi.ui.screens.settings.dns

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.usesTlsRoots
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory

internal fun DnsUiState.showsTlsRoots(isVpn: Boolean): Boolean =
    tlsRootsPem.isNotBlank() ||
        (
            isVpn && dnsMode == DnsModeEncrypted && dnsProviderId == DnsProviderCustom &&
                usesTlsRoots(encryptedDnsProtocol)
        )

@Composable
internal fun rememberTlsRootsField(saved: String): DnsInputField =
    DnsInputField(saved, rememberSaveable(saved) { mutableStateOf(saved) })

@Composable
internal fun DnsTlsRootsSection(
    field: DnsInputField,
    onSave: (String) -> Unit,
) {
    val pem = field.value
    val valid = pem.isBlank() || isCertificatePem(pem)
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
        RipDpiTextField(
            value = pem,
            onValueChange = field::update,
            decoration =
                RipDpiTextFieldDecoration(
                    testTag = RipDpiTestTags.DnsTlsRoots,
                    label = stringResource(R.string.dns_tls_roots_label),
                    placeholder = "-----BEGIN CERTIFICATE-----",
                    errorText = stringResource(R.string.dns_tls_roots_error).takeUnless { valid },
                ),
            behavior = RipDpiTextFieldBehavior(singleLine = false),
        )
        RipDpiButton(
            text = stringResource(R.string.config_save),
            onClick = { onSave(pem.trim()) },
            enabled = valid && field.changed,
            modifier = Modifier.fillMaxWidth().ripDpiTestTag(RipDpiTestTags.DnsTlsRootsSave),
        )
    }
}

internal fun isCertificatePem(pem: String): Boolean {
    val rest = pem.replace(CertificateBlock, "")
    val blocks = CertificateBlock.findAll(pem).map { it.value }.toList()
    return blocks.isNotEmpty() && "-----" !in rest &&
        blocks.all { block ->
            try {
                CertificateFactory.getInstance("X.509").generateCertificate(block.byteInputStream()) != null
            } catch (_: CertificateException) {
                false
            }
        }
}

private val CertificateBlock =
    Regex("-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----", RegexOption.DOT_MATCHES_ALL)
