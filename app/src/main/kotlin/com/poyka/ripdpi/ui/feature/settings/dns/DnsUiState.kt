package com.poyka.ripdpi.ui.feature.settings.dns

import androidx.compose.runtime.Stable
import com.poyka.ripdpi.data.dns.EncryptedDnsOdohConfigSourceBundled
import com.poyka.ripdpi.data.dns.EncryptedDnsOdohConfigSourceCustomBytes
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolOdoh
import com.poyka.ripdpi.data.dns.canonicalDefaultEncryptedDnsSettings
import com.poyka.ripdpi.diagnostics.model.network.SystemPrivateDnsStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import java.net.URI

private val DefaultDnsUiSeed = canonicalDefaultEncryptedDnsSettings()
private const val MaxDnsPort = 65_535
internal const val MillisecondsPerSecond = 1_000
internal const val LegacyOdohConfigSourceCustom = "custom"

internal fun usesTlsRoots(protocol: String): Boolean =
    protocol == EncryptedDnsProtocolDoh || protocol == EncryptedDnsProtocolDot || protocol == EncryptedDnsProtocolOdoh

@Stable
data class DnsUiState(
    val dnsIp: String = DefaultDnsUiSeed.dnsIp,
    val dnsMode: String = DefaultDnsUiSeed.mode,
    val dnsProviderId: String = DefaultDnsUiSeed.providerId,
    val encryptedDnsProtocol: String = DefaultDnsUiSeed.encryptedDnsProtocol,
    val encryptedDnsHost: String = DefaultDnsUiSeed.encryptedDnsHost,
    val encryptedDnsPort: Int = DefaultDnsUiSeed.encryptedDnsPort,
    val encryptedDnsTlsServerName: String = DefaultDnsUiSeed.encryptedDnsTlsServerName,
    val encryptedDnsBootstrapIps: ImmutableList<String> = DefaultDnsUiSeed.encryptedDnsBootstrapIps.toImmutableList(),
    val encryptedDnsDohUrl: String = DefaultDnsUiSeed.encryptedDnsDohUrl,
    val encryptedDnsDnscryptProviderName: String = "",
    val encryptedDnsDnscryptPublicKey: String = "",
    val odoh: OdohResolverFields = OdohResolverFields(),
    // Informational-only: whether the Android system "Private DNS" feature is
    // configured. Never a VPN DNS policy source; used to surface an educational
    // note (and a conditional warning) in the DNS settings screen.
    val systemPrivateDnsStatus: String = SystemPrivateDnsStatus.UNKNOWN.wireValue,
    val tlsRootsPem: String = "",
    val bypassesRelay: Boolean = false,
)

@Stable
data class OdohResolverFields(
    val proxyUrl: String = "",
    val proxyOperatorId: String = "",
    val targetHost: String = "",
    val targetPath: String = "",
    val targetOperatorId: String = "",
    val configSource: String = "",
    val configsHex: String = "",
    val configsRetrievedAtSecs: Long = 0L,
    val configsTtlSecs: Long = 0L,
)

enum class OdohResolverField {
    ProxyUrl,
    ProxyOperator,
    TargetHost,
    TargetPath,
    TargetOperator,
    ConfigSource,
    Configs,
    RetrievedAt,
    Ttl,
}

fun OdohResolverFields.isValid(nowSecs: Long): Boolean = invalidFields(nowSecs).isEmpty()

fun OdohResolverFields.invalidFields(nowSecs: Long): List<OdohResolverField> {
    val knownSource =
        configSource == EncryptedDnsOdohConfigSourceBundled ||
            configSource == EncryptedDnsOdohConfigSourceCustomBytes ||
            configSource == LegacyOdohConfigSourceCustom
    val targetOperatorValid =
        targetOperatorId.isNotBlank() && !proxyOperatorId.equals(targetOperatorId, ignoreCase = true)
    return buildList {
        if (!hasValidProxyUrl()) add(OdohResolverField.ProxyUrl)
        if (proxyOperatorId.isBlank()) add(OdohResolverField.ProxyOperator)
        if (targetHost.isBlank()) add(OdohResolverField.TargetHost)
        if (!targetPath.startsWith('/')) add(OdohResolverField.TargetPath)
        if (!targetOperatorValid) add(OdohResolverField.TargetOperator)
        if (!knownSource) add(OdohResolverField.ConfigSource)
        if (!hasSupportedConfigWire()) add(OdohResolverField.Configs)
        if (configsRetrievedAtSecs <= 0 || (configsTtlSecs > 0 && !hasFreshConfig(nowSecs))) {
            add(OdohResolverField.RetrievedAt)
        }
        if (configsTtlSecs <= 0) add(OdohResolverField.Ttl)
    }
}

private fun OdohResolverFields.hasValidProxyUrl(): Boolean {
    val url = runCatching { URI(proxyUrl.trim()) }.getOrNull() ?: return false
    return url.scheme.equals("https", ignoreCase = true) &&
        !url.host.isNullOrBlank() &&
        (url.port == -1 || url.port in 1..MaxDnsPort)
}

fun OdohResolverFields.hasFreshConfig(nowSecs: Long): Boolean =
    configsRetrievedAtSecs > 0 &&
        configsTtlSecs > 0 &&
        configsRetrievedAtSecs <= Long.MAX_VALUE - configsTtlSecs &&
        configsRetrievedAtSecs + configsTtlSecs > nowSecs
