package com.poyka.ripdpi.ui.screens.settings.dns

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.defaultEncryptedDnsPort
import com.poyka.ripdpi.ui.components.inputs.checkNotLocalIp
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState

private const val dnsPortMax = 65535
private val DnsCryptPublicKeyPattern = Regex("^[0-9a-fA-F]{64}$")

internal data class DnsSettingsInputState(
    val plainDnsInput: String,
    val onPlainDnsInputChange: (String) -> Unit,
    val customDohUrl: String,
    val onCustomDohUrlChange: (String) -> Unit,
    val customDotHost: String,
    val onCustomDotHostChange: (String) -> Unit,
    val customDnsCryptHost: String,
    val onCustomDnsCryptHostChange: (String) -> Unit,
    val portInput: String,
    val onPortInputChange: (String) -> Unit,
    val tlsServerNameInput: String,
    val onTlsServerNameInputChange: (String) -> Unit,
    val bootstrapInput: String,
    val onBootstrapInputChange: (String) -> Unit,
    val dnscryptProviderInput: String,
    val onDnscryptProviderInputChange: (String) -> Unit,
    val dnscryptPublicKeyInput: String,
    val onDnscryptPublicKeyInputChange: (String) -> Unit,
    val odoh: OdohInputState,
    val dirty: Boolean,
)

internal class DnsInputField(
    private val saved: String,
    private val state: MutableState<String>,
) {
    val value: String get() = state.value
    val changed: Boolean get() = value.trim() != saved.trim()

    fun update(value: String) {
        state.value = value
    }
}

@Composable
internal fun rememberDnsInputField(
    dns: DnsUiState,
    saved: String,
): DnsInputField {
    val state = rememberSaveable(saved, dns.encryptedDnsProtocol) { mutableStateOf(saved) }
    return DnsInputField(saved, state)
}

internal data class DnsSettingsValidation(
    val trimmedPlainDns: String,
    val normalizedBootstrapIps: List<String>,
    val bootstrapIpsValid: Boolean,
    val plainDnsValid: Boolean,
    val plainDnsNeedsIpv6: Boolean,
    val plainDnsDirty: Boolean,
    val trimmedDohUrl: String,
    val customDohValid: Boolean,
    val customDohDirty: Boolean,
    val trimmedDotHost: String,
    val trimmedDotTlsServerName: String,
    val dotPort: Int,
    val customDotValid: Boolean,
    val customDotDirty: Boolean,
    val trimmedDnsCryptHost: String,
    val dnscryptPort: Int,
    val trimmedDnsCryptProvider: String,
    val trimmedDnsCryptPublicKey: String,
    val dnscryptPublicKeyValid: Boolean,
    val customDnsCryptValid: Boolean,
    val customDnsCryptDirty: Boolean,
)

@Composable
internal fun rememberDnsSettingsInputState(dns: DnsUiState): DnsSettingsInputState {
    val isTlsResolver =
        dns.encryptedDnsProtocol == EncryptedDnsProtocolDot ||
            dns.encryptedDnsProtocol == EncryptedDnsProtocolDoq
    val isDnsCrypt = dns.encryptedDnsProtocol == EncryptedDnsProtocolDnsCrypt
    val isDoh = dns.encryptedDnsProtocol == EncryptedDnsProtocolDoh
    val savedBootstrap = dns.encryptedDnsBootstrapIps.joinToString(separator = ", ")
    val plainDns = rememberDnsInputField(dns, if (dns.dnsMode == DnsModePlainUdp) dns.dnsIp else "")
    val dohUrl = rememberDnsInputField(dns, if (isDoh) dns.encryptedDnsDohUrl else "")
    val dotHost = rememberDnsInputField(dns, if (isTlsResolver) dns.encryptedDnsHost else "")
    val dnscryptHost = rememberDnsInputField(dns, if (isDnsCrypt) dns.encryptedDnsHost else "")
    val port = rememberDnsInputField(dns, encryptedPortInput(dns))
    val tlsServerName = rememberDnsInputField(dns, if (isTlsResolver) dns.encryptedDnsTlsServerName else "")
    val bootstrap = rememberDnsInputField(dns, savedBootstrap)
    val dnscryptProvider = rememberDnsInputField(dns, if (isDnsCrypt) dns.encryptedDnsDnscryptProviderName else "")
    val dnscryptPublicKey = rememberDnsInputField(dns, if (isDnsCrypt) dns.encryptedDnsDnscryptPublicKey else "")
    val odoh = rememberOdohInputState(dns)
    val fields =
        listOf(plainDns, dohUrl, dotHost, dnscryptHost, port, tlsServerName, dnscryptProvider, dnscryptPublicKey)
    return DnsSettingsInputState(
        plainDnsInput = plainDns.value,
        onPlainDnsInputChange = plainDns::update,
        customDohUrl = dohUrl.value,
        onCustomDohUrlChange = dohUrl::update,
        customDotHost = dotHost.value,
        onCustomDotHostChange = dotHost::update,
        customDnsCryptHost = dnscryptHost.value,
        onCustomDnsCryptHostChange = dnscryptHost::update,
        portInput = port.value,
        onPortInputChange = port::update,
        tlsServerNameInput = tlsServerName.value,
        onTlsServerNameInputChange = tlsServerName::update,
        bootstrapInput = bootstrap.value,
        onBootstrapInputChange = bootstrap::update,
        dnscryptProviderInput = dnscryptProvider.value,
        onDnscryptProviderInputChange = dnscryptProvider::update,
        dnscryptPublicKeyInput = dnscryptPublicKey.value,
        onDnscryptPublicKeyInputChange = dnscryptPublicKey::update,
        odoh = odoh,
        dirty =
            fields.any(DnsInputField::changed) || odoh.changed ||
                parseBootstrapIps(bootstrap.value) != parseBootstrapIps(savedBootstrap),
    )
}

@Composable
internal fun rememberDnsSettingsValidation(
    dns: DnsUiState,
    selectedProtocol: String,
    input: DnsSettingsInputState,
    ipv6Enabled: Boolean,
    vpnMode: Boolean,
): DnsSettingsValidation {
    val normalizedBootstrapIps = remember(input.bootstrapInput) { parseBootstrapIps(input.bootstrapInput) }
    return DnsSettingsValidation(
        dns = dns,
        selectedProtocol = selectedProtocol,
        input = input,
        normalizedBootstrapIps = normalizedBootstrapIps,
        ipv6Enabled = ipv6Enabled,
        vpnMode = vpnMode,
    )
}

internal fun selectedResolverOption(dns: DnsUiState): DnsResolverOption? =
    resolverOptions.firstOrNull {
        dns.dnsMode == DnsModeEncrypted &&
            dns.encryptedDnsProtocol == EncryptedDnsProtocolDoh &&
            it.providerId == dns.dnsProviderId
    }

private fun encryptedPortInput(dns: DnsUiState): String =
    if (dns.encryptedDnsProtocol == EncryptedDnsProtocolDot ||
        dns.encryptedDnsProtocol == EncryptedDnsProtocolDoq ||
        dns.encryptedDnsProtocol == EncryptedDnsProtocolDnsCrypt
    ) {
        (dns.encryptedDnsPort.takeIf { it > 0 } ?: defaultEncryptedDnsPort(dns.encryptedDnsProtocol)).toString()
    } else {
        ""
    }

private fun DnsSettingsValidation(
    dns: DnsUiState,
    selectedProtocol: String,
    input: DnsSettingsInputState,
    normalizedBootstrapIps: List<String>,
    ipv6Enabled: Boolean,
    vpnMode: Boolean,
): DnsSettingsValidation {
    val trimmedPlainDns = input.plainDnsInput.trim()
    val plainDnsAddressValid = trimmedPlainDns.isNotEmpty() && checkNotLocalIp(trimmedPlainDns)
    // Same predicate as the VPN Builder DNS check (any ':' address, ::ffff:a.b.c.d included),
    // which refuses to start the VPN with such a server while IPv6 is off. Proxy mode is unaffected.
    val plainDnsNeedsIpv6 = vpnMode && plainDnsAddressValid && ':' in trimmedPlainDns && !ipv6Enabled
    val trimmedDohUrl = input.customDohUrl.trim()
    val trimmedDotHost = input.customDotHost.trim()
    val trimmedDotTlsServerName = input.tlsServerNameInput.trim()
    val trimmedDnsCryptHost = input.customDnsCryptHost.trim()
    val trimmedDnsCryptProvider = input.dnscryptProviderInput.trim()
    val trimmedDnsCryptPublicKey = input.dnscryptPublicKeyInput.trim()
    val dotPort = input.portInput.toIntOrNull() ?: 0
    val dnscryptPort = input.portInput.toIntOrNull() ?: 0
    val bootstrapIpsValid = normalizedBootstrapIps.isNotEmpty() && normalizedBootstrapIps.all(::checkNotLocalIp)
    val dnscryptPublicKeyValid = trimmedDnsCryptPublicKey.matches(DnsCryptPublicKeyPattern)
    return DnsSettingsValidation(
        trimmedPlainDns = trimmedPlainDns,
        normalizedBootstrapIps = normalizedBootstrapIps,
        bootstrapIpsValid = bootstrapIpsValid,
        plainDnsValid = plainDnsAddressValid && !plainDnsNeedsIpv6,
        plainDnsNeedsIpv6 = plainDnsNeedsIpv6,
        plainDnsDirty = dns.dnsMode != DnsModePlainUdp || trimmedPlainDns != dns.dnsIp,
        trimmedDohUrl = trimmedDohUrl,
        customDohValid = isValidHttpsUrl(trimmedDohUrl) && bootstrapIpsValid,
        customDohDirty = dns.isCustomDohDirty(trimmedDohUrl, normalizedBootstrapIps),
        trimmedDotHost = trimmedDotHost,
        trimmedDotTlsServerName = trimmedDotTlsServerName,
        dotPort = dotPort,
        customDotValid =
            trimmedDotHost.isNotEmpty() &&
                dotPort in 1..dnsPortMax &&
                trimmedDotTlsServerName.isNotEmpty() &&
                bootstrapIpsValid,
        customDotDirty =
            dns.isCustomDotDirty(
                protocol = selectedProtocol,
                host = trimmedDotHost,
                port = dotPort,
                tlsServerName = trimmedDotTlsServerName,
                bootstrapIps = normalizedBootstrapIps,
            ),
        trimmedDnsCryptHost = trimmedDnsCryptHost,
        dnscryptPort = dnscryptPort,
        trimmedDnsCryptProvider = trimmedDnsCryptProvider,
        trimmedDnsCryptPublicKey = trimmedDnsCryptPublicKey,
        dnscryptPublicKeyValid = dnscryptPublicKeyValid,
        customDnsCryptValid =
            trimmedDnsCryptHost.isNotEmpty() &&
                dnscryptPort in 1..dnsPortMax &&
                trimmedDnsCryptProvider.isNotEmpty() &&
                dnscryptPublicKeyValid &&
                bootstrapIpsValid,
        customDnsCryptDirty =
            dns.isCustomDnsCryptDirty(
                host = trimmedDnsCryptHost,
                port = dnscryptPort,
                provider = trimmedDnsCryptProvider,
                publicKey = trimmedDnsCryptPublicKey,
                bootstrapIps = normalizedBootstrapIps,
            ),
    )
}

private fun DnsUiState.isCustomDohDirty(
    dohUrl: String,
    bootstrapIps: List<String>,
): Boolean =
    dnsMode != DnsModeEncrypted ||
        encryptedDnsProtocol != EncryptedDnsProtocolDoh ||
        dnsProviderId != DnsProviderCustom ||
        dohUrl != encryptedDnsDohUrl ||
        bootstrapIps != encryptedDnsBootstrapIps

private fun DnsUiState.isCustomDotDirty(
    protocol: String,
    host: String,
    port: Int,
    tlsServerName: String,
    bootstrapIps: List<String>,
): Boolean =
    dnsMode != DnsModeEncrypted ||
        encryptedDnsProtocol != protocol ||
        dnsProviderId != DnsProviderCustom ||
        host != encryptedDnsHost ||
        port != savedEncryptedDnsPort() ||
        tlsServerName != encryptedDnsTlsServerName ||
        bootstrapIps != encryptedDnsBootstrapIps

private fun DnsUiState.isCustomDnsCryptDirty(
    host: String,
    port: Int,
    provider: String,
    publicKey: String,
    bootstrapIps: List<String>,
): Boolean =
    dnsMode != DnsModeEncrypted ||
        encryptedDnsProtocol != EncryptedDnsProtocolDnsCrypt ||
        dnsProviderId != DnsProviderCustom ||
        host != encryptedDnsHost ||
        port != savedEncryptedDnsPort() ||
        provider != encryptedDnsDnscryptProviderName ||
        publicKey != encryptedDnsDnscryptPublicKey ||
        bootstrapIps != encryptedDnsBootstrapIps

// A saved port of 0 means the protocol default, which the port field shows; comparing with 0 would read as an edit.
private fun DnsUiState.savedEncryptedDnsPort(): Int =
    encryptedDnsPort.takeIf { it > 0 } ?: defaultEncryptedDnsPort(encryptedDnsProtocol)
