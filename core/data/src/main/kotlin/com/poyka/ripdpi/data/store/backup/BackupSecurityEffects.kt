package com.poyka.ripdpi.data.store.backup

import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.dns.dnsProviderById
import com.poyka.ripdpi.data.dns.effectiveRelayDnsOverTunnelEnabled
import com.poyka.ripdpi.data.strategy.DhtMitigationModeBypass
import com.poyka.ripdpi.data.strategy.normalizeDhtMitigationMode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.proto.VpnEngineFailureAction
import java.net.URI

private const val MaxHostLength = 253
private val HiddenCharacters = Regex("[^!-~]")

data class BackupSecurityEffects(
    val dnsServer: String? = null,
    val trustsPrivateCertificates: Boolean = false,
    val skipsCertificateCheck: Boolean = false,
    val allowsStrategyRollback: Boolean = false,
    val letsTrafficBypassVpn: Boolean = false,
)

internal fun AppSettings.backupSecurityEffects(): BackupSecurityEffects =
    BackupSecurityEffects(
        dnsServer = activeDnsSettings().customServer(),
        trustsPrivateCertificates =
            listOf(
                encryptedDnsTlsRootsPem,
                relayTuicRootCertificatePem,
                relayTrojanRootCertificatePem,
                relayMasqueRootCertificatePem,
            ).any(String::isNotBlank),
        skipsCertificateCheck = wsTunnelAllowInsecureSni,
        allowsStrategyRollback = strategyPackAllowRollbackOverride,
        letsTrafficBypassVpn =
            vpnEngineFailureAction == VpnEngineFailureAction.VPN_ENGINE_FAILURE_ACTION_STOP ||
                !effectiveRelayDnsOverTunnelEnabled() ||
                (!fullTunnelMode && (hasSplitTunnelApps() || bypassesDhtRoutes())),
    )

private fun AppSettings.hasSplitTunnelApps(): Boolean =
    splitTunnelMode !in setOf("", "off") && splitTunnelPackagesCount > 0

private fun AppSettings.bypassesDhtRoutes(): Boolean =
    normalizeDhtMitigationMode(dhtMitigationMode) == DhtMitigationModeBypass

private fun ActiveDnsSettings.customServer(): String? {
    if (dnsProviderById(providerId)?.protocol == encryptedDnsProtocol) return null
    val names =
        if (encryptedDnsProtocol == EncryptedDnsProtocolDnsCrypt) {
            listOf(encryptedDnsHost, encryptedDnsDnscryptProviderName) + encryptedDnsBootstrapIps
        } else {
            listOf(
                hostOf(encryptedDnsDohUrl),
                hostOf(encryptedDnsOdohProxyUrl),
                encryptedDnsHost,
                encryptedDnsTlsServerName,
                encryptedDnsOdohTargetHost,
            )
        }
    return names
        .filter(String::isNotBlank)
        .distinct()
        .ifEmpty { listOf(dnsIp) }
        .joinToString { it.replace(HiddenCharacters, "?").take(MaxHostLength) }
}

private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url
