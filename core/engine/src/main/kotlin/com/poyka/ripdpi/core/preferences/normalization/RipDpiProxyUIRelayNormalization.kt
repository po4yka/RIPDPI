package com.poyka.ripdpi.core.preferences.normalization

import com.poyka.ripdpi.core.MaxValidPortNumber
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.data.DefaultRelayLocalSocksHost
import com.poyka.ripdpi.data.DefaultRelayLocalSocksPort
import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.RelayKindOff
import com.poyka.ripdpi.data.RelayKindShadowTlsV3
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.normalizeRelayKind
import com.poyka.ripdpi.data.normalizeRelayStringList
import com.poyka.ripdpi.data.normalizeRelayVlessTransport
import com.poyka.ripdpi.data.normalizeTuicCongestionControl
import com.poyka.ripdpi.data.relay.relayProfileSupportsUdpAssociation

internal fun normalizeRelayConfig(config: RipDpiRelayConfig): RipDpiRelayConfig {
    val normalizedKind = normalizeRelayKind(config.kind)
    val vlessTransport = normalizeRelayVlessTransport(config.vlessTransport, normalizedKind)
    return config.copy(
        enabled = config.enabled && normalizedKind != RelayKindOff,
        kind = normalizedKind,
        profileId = config.profileId.trim().ifBlank { DefaultRelayProfileId },
        outboundBindIp = config.outboundBindIp.trim(),
        server = config.server.trim(),
        serverPort = config.serverPort.takeIf { it in 1..MaxValidPortNumber } ?: 443,
        serverName = config.serverName.trim(),
        realityPublicKey = config.realityPublicKey.trim(),
        realityShortId = config.realityShortId.trim(),
        vlessFlow = config.vlessFlow.trim(),
        vlessTransport = vlessTransport,
        xhttpPath = config.xhttpPath.trim(),
        xhttpHost = config.xhttpHost.trim(),
        xhttpMode = config.xhttpMode.trim().ifBlank { com.poyka.ripdpi.data.relay.RelayXhttpModeAuto },
        chainEntryServer = config.chainEntryServer.trim(),
        chainEntryPort = config.chainEntryPort.takeIf { it in 1..MaxValidPortNumber } ?: 443,
        chainEntryServerName = config.chainEntryServerName.trim(),
        chainEntryPublicKey = config.chainEntryPublicKey.trim(),
        chainEntryShortId = config.chainEntryShortId.trim(),
        chainEntryProfileId = config.chainEntryProfileId.trim(),
        chainExitServer = config.chainExitServer.trim(),
        chainExitPort = config.chainExitPort.takeIf { it in 1..MaxValidPortNumber } ?: 443,
        chainExitServerName = config.chainExitServerName.trim(),
        chainExitPublicKey = config.chainExitPublicKey.trim(),
        chainExitShortId = config.chainExitShortId.trim(),
        chainExitProfileId = config.chainExitProfileId.trim(),
        chainMiddleProfileIds = normalizeRelayStringList(config.chainMiddleProfileIds),
        masqueUrl = config.masqueUrl.trim(),
        tuicCongestionControl = normalizeTuicCongestionControl(config.tuicCongestionControl),
        tuicRootCertificatePem = config.tuicRootCertificatePem?.trim()?.ifBlank { null },
        trojanRootCertificatePem = config.trojanRootCertificatePem?.trim()?.ifBlank { null },
        masqueRootCertificatePem = config.masqueRootCertificatePem?.trim()?.ifBlank { null },
        tuicAlpn = config.tuicAlpn?.trim()?.ifBlank { null },
        shadowTlsInnerProfileId = config.shadowTlsInnerProfileId.trim(),
        naivePath = config.naivePath.trim(),
        appsScriptScriptIds = normalizeRelayStringList(config.appsScriptScriptIds),
        appsScriptGoogleIp = config.appsScriptGoogleIp.trim(),
        appsScriptFrontDomain = config.appsScriptFrontDomain.trim(),
        appsScriptSniHosts = normalizeRelayStringList(config.appsScriptSniHosts),
        appsScriptVerifySsl = config.appsScriptVerifySsl,
        appsScriptParallelRelay = config.appsScriptParallelRelay,
        appsScriptDirectHosts = normalizeRelayStringList(config.appsScriptDirectHosts),
        localSocksHost = config.localSocksHost.ifBlank { DefaultRelayLocalSocksHost },
        localSocksPort = config.localSocksPort.takeIf { it in 1..MaxValidPortNumber } ?: DefaultRelayLocalSocksPort,
        udpEnabled =
            if (normalizedKind in
                setOf(RelayKindVless, RelayKindVlessReality)
            ) {
                config.udpEnabled
            } else {
                relayProfileSupportsUdpAssociation(
                    normalizedKind,
                    config.udpEnabled,
                    config.vlessTransport,
                    config.vlessFlow,
                )
            },
        tcpFallbackEnabled = normalizedKind != RelayKindShadowTlsV3 && config.tcpFallbackEnabled,
    )
}
