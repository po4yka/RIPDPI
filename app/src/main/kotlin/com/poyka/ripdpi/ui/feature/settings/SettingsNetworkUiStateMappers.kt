package com.poyka.ripdpi.ui.feature.settings

import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.effectiveRelayDnsOverTunnelEnabled
import com.poyka.ripdpi.data.toRelaySettingsModel
import com.poyka.ripdpi.diagnostics.model.network.SystemPrivateDnsStatus
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverFields
import kotlinx.collections.immutable.toImmutableList

internal fun AppSettings.buildDnsUiState(
    activeDns: ActiveDnsSettings,
    systemPrivateDnsStatus: SystemPrivateDnsStatus = SystemPrivateDnsStatus.UNKNOWN,
): DnsUiState =
    DnsUiState(
        dnsIp = activeDns.dnsIp,
        dnsMode = activeDns.mode,
        dnsProviderId = activeDns.providerId,
        encryptedDnsProtocol = activeDns.encryptedDnsProtocol,
        encryptedDnsHost = activeDns.encryptedDnsHost,
        encryptedDnsPort = activeDns.encryptedDnsPort,
        encryptedDnsTlsServerName = activeDns.encryptedDnsTlsServerName,
        encryptedDnsBootstrapIps = activeDns.encryptedDnsBootstrapIps.toImmutableList(),
        encryptedDnsDohUrl = activeDns.encryptedDnsDohUrl,
        encryptedDnsDnscryptProviderName = activeDns.encryptedDnsDnscryptProviderName,
        encryptedDnsDnscryptPublicKey = activeDns.encryptedDnsDnscryptPublicKey,
        odoh =
            OdohResolverFields(
                proxyUrl = activeDns.encryptedDnsOdohProxyUrl,
                proxyOperatorId = activeDns.encryptedDnsOdohProxyOperatorId,
                targetHost = activeDns.encryptedDnsOdohTargetHost,
                targetPath = activeDns.encryptedDnsOdohTargetPath,
                targetOperatorId = activeDns.encryptedDnsOdohTargetOperatorId,
                configSource = activeDns.encryptedDnsOdohConfigSource,
                configsHex = activeDns.encryptedDnsOdohConfigsHex,
                configsRetrievedAtSecs = activeDns.encryptedDnsOdohConfigsRetrievedAtSecs,
                configsTtlSecs = activeDns.encryptedDnsOdohConfigsTtlSecs,
            ),
        systemPrivateDnsStatus = systemPrivateDnsStatus.wireValue,
        tlsRootsPem = encryptedDnsTlsRootsPem,
        bypassesRelay = toRelaySettingsModel().enabled && !effectiveRelayDnsOverTunnelEnabled(),
    )

internal fun AppSettings.buildProxyUiState(): ProxyNetworkUiState =
    ProxyNetworkUiState(
        proxyIp = proxyIp.ifEmpty { "127.0.0.1" },
        proxyPort = proxyPort.takeIf { it > 0 } ?: 1080,
        maxConnections = maxConnections.takeIf { it > 0 } ?: 512,
        bufferSize = bufferSize.takeIf { it > 0 } ?: 16_384,
        noDomain = noDomain,
        tcpFastOpen = tcpFastOpen,
        mixedInboundEnabled = mixedInboundEnabled,
        udpAssociateEnabled = !hasUdpAssociateEnabled() || udpAssociateEnabled,
        allowLan = proxyAllowLan,
        lanAuthToken = proxyLanAuthToken,
        appendHttpProxy = appendHttpProxy,
    )

internal fun AppSettings.hasActiveInsecureWsTunnelSni(): Boolean =
    wsTunnelAllowInsecureSni && wsTunnelFakeSni.isNotBlank()
