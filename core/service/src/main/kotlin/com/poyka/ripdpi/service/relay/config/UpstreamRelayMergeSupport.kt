package com.poyka.ripdpi.service.relay.config

import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayFinalmaskConfig
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.relay.normalizeRealityServerName

internal fun mergeRelayConfig(
    config: RipDpiRelayConfig,
    profile: RelayProfileRecord?,
): RipDpiRelayConfig {
    if (profile == null) {
        return if (config.kind == RelayKindVlessReality) {
            config.copy(
                serverName = requireNotNull(normalizeRealityServerName(config.serverName)),
                realityPublicKey = config.realityPublicKey.trim(),
                realityShortId = config.realityShortId.trim(),
            )
        } else {
            config
        }
    }
    return config.copy(
        kind = profile.kind.ifBlank { config.kind },
        outboundBindIp = profile.outboundBindIp.ifBlank { config.outboundBindIp },
        server = profile.server.ifBlank { config.server },
        serverPort = profile.serverPort,
        serverName =
            if (profile.kind == RelayKindVlessReality) {
                requireNotNull(normalizeRealityServerName(profile.serverName))
            } else {
                profile.serverName.ifBlank { config.serverName }
            },
        hysteriaPortHopping = profile.hysteriaPortHopping,
        hysteriaRealm = profile.hysteriaRealm,
        realityPublicKey = profile.realityPublicKey.trim(),
        realityShortId = profile.realityShortId.trim(),
        vlessFlow = profile.vlessFlow,
        vlessTransport = profile.vlessTransport.ifBlank { config.vlessTransport },
        xhttpPath = if (profile.vlessTransport == RelayVlessTransportXhttp) profile.xhttpPath else config.xhttpPath,
        xhttpHost = if (profile.vlessTransport == RelayVlessTransportXhttp) profile.xhttpHost else config.xhttpHost,
        xhttpMode = profile.xhttpMode,
        xhttpMaxConnections = profile.xhttpMaxConnections,
        cloudflareTunnelMode = profile.cloudflareTunnelMode.ifBlank { config.cloudflareTunnelMode },
        cloudflarePublishLocalOriginUrl =
            profile.cloudflarePublishLocalOriginUrl.ifBlank { config.cloudflarePublishLocalOriginUrl },
        cloudflareCredentialsRef = profile.cloudflareCredentialsRef.ifBlank { config.cloudflareCredentialsRef },
        chainEntryServer = profile.chainEntryServer.ifBlank { config.chainEntryServer },
        chainEntryPort = profile.chainEntryPort,
        chainEntryServerName = profile.chainEntryServerName.ifBlank { config.chainEntryServerName },
        chainEntryPublicKey = profile.chainEntryPublicKey.ifBlank { config.chainEntryPublicKey },
        chainEntryShortId = profile.chainEntryShortId,
        chainEntryProfileId = profile.chainEntryProfileId.ifBlank { config.chainEntryProfileId },
        chainExitServer = profile.chainExitServer.ifBlank { config.chainExitServer },
        chainExitPort = profile.chainExitPort,
        chainExitServerName = profile.chainExitServerName.ifBlank { config.chainExitServerName },
        chainExitPublicKey = profile.chainExitPublicKey.ifBlank { config.chainExitPublicKey },
        chainExitShortId = profile.chainExitShortId,
        chainExitProfileId = profile.chainExitProfileId.ifBlank { config.chainExitProfileId },
        chainMiddleProfileIds =
            profile.chainMiddleProfileIds.takeIf {
                it.isNotEmpty()
            } ?: config.chainMiddleProfileIds,
        masqueUrl = profile.masqueUrl.ifBlank { config.masqueUrl },
        masqueTcpProtocol = profile.masqueTcpProtocol.ifBlank { config.masqueTcpProtocol },
        masqueUseHttp2Fallback = profile.masqueUseHttp2Fallback,
        masqueCloudflareGeohashEnabled = profile.masqueCloudflareGeohashEnabled,
        tuicZeroRtt = profile.tuicZeroRtt,
        tuicCongestionControl = profile.tuicCongestionControl,
        tuicRootCertificatePem = profile.tuicRootCertificatePem.ifBlank { null },
        trojanRootCertificatePem = profile.trojanRootCertificatePem.ifBlank { null },
        masqueRootCertificatePem = profile.masqueRootCertificatePem.ifBlank { null },
        tuicAlpn = profile.tuicAlpn.ifBlank { null },
        shadowTlsInnerProfileId = profile.shadowTlsInnerProfileId.ifBlank { config.shadowTlsInnerProfileId },
        naivePath = profile.naivePath.ifBlank { config.naivePath },
        mieruProtocol = profile.mieruProtocol.ifBlank { config.mieruProtocol },
        mieruMultiplexing = profile.mieruMultiplexing.ifBlank { config.mieruMultiplexing },
        mieruMtu = profile.mieruMtu,
        mieruHandshakeMode = profile.mieruHandshakeMode,
        mieruTrafficPattern = profile.mieruTrafficPattern,
        sshAuthType = profile.sshAuthType.ifBlank { config.sshAuthType },
        sshHostKeyFingerprint = profile.sshHostKeyFingerprint,
        sshStrictHostKey = profile.sshStrictHostKey,
        appsScriptScriptIds = profile.appsScriptScriptIds.takeIf { it.isNotEmpty() } ?: config.appsScriptScriptIds,
        appsScriptGoogleIp = profile.appsScriptGoogleIp.ifBlank { config.appsScriptGoogleIp },
        appsScriptFrontDomain = profile.appsScriptFrontDomain.ifBlank { config.appsScriptFrontDomain },
        appsScriptSniHosts = profile.appsScriptSniHosts.takeIf { it.isNotEmpty() } ?: config.appsScriptSniHosts,
        appsScriptVerifySsl = profile.appsScriptVerifySsl,
        appsScriptParallelRelay = profile.appsScriptParallelRelay,
        appsScriptDirectHosts =
            profile.appsScriptDirectHosts.takeIf { it.isNotEmpty() } ?: config.appsScriptDirectHosts,
        ptBridgeLine = profile.ptBridgeLine.ifBlank { config.ptBridgeLine },
        ptWebTunnelUrl = profile.ptWebTunnelUrl.ifBlank { config.ptWebTunnelUrl },
        ptSnowflakeBrokerUrl = profile.ptSnowflakeBrokerUrl.ifBlank { config.ptSnowflakeBrokerUrl },
        ptSnowflakeFrontDomain = profile.ptSnowflakeFrontDomain.ifBlank { config.ptSnowflakeFrontDomain },
        localSocksHost = profile.localSocksHost.ifBlank { config.localSocksHost },
        localSocksPort = profile.localSocksPort,
        udpEnabled = profile.udpEnabled,
        tcpFallbackEnabled = profile.tcpFallbackEnabled,
        finalmask = mergeFinalmask(config.finalmask, profile),
    )
}

private fun mergeFinalmask(
    finalmask: RipDpiRelayFinalmaskConfig,
    profile: RelayProfileRecord,
): RipDpiRelayFinalmaskConfig =
    finalmask.copy(
        type = profile.finalmaskType.ifBlank { finalmask.type },
        headerHex = profile.finalmaskHeaderHex.ifBlank { finalmask.headerHex },
        trailerHex = profile.finalmaskTrailerHex.ifBlank { finalmask.trailerHex },
        randRange = profile.finalmaskRandRange.ifBlank { finalmask.randRange },
        sudokuSeed = profile.finalmaskSudokuSeed.ifBlank { finalmask.sudokuSeed },
        fragmentPackets = profile.finalmaskFragmentPackets.takeIf { it > 0 } ?: finalmask.fragmentPackets,
        fragmentMinBytes = profile.finalmaskFragmentMinBytes.takeIf { it > 0 } ?: finalmask.fragmentMinBytes,
        fragmentMaxBytes = profile.finalmaskFragmentMaxBytes.takeIf { it > 0 } ?: finalmask.fragmentMaxBytes,
    )
