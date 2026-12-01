package com.poyka.ripdpi.core.preferences

import com.poyka.ripdpi.core.RipDpiHostsConfig
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.data.normalizeRelayVlessTransport
import com.poyka.ripdpi.data.normalizeRelayXhttpMode
import com.poyka.ripdpi.data.setAdvancedTcpSignatureRequested
import com.poyka.ripdpi.data.strategy.entropyModeToProto
import com.poyka.ripdpi.data.strategy.normalizeFakeTlsSource
import com.poyka.ripdpi.data.strategy.normalizeIpIdMode
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import com.poyka.ripdpi.data.strategy.setGroupActivationFilterCompat
import com.poyka.ripdpi.data.strategy.setStrategyChains
import com.poyka.ripdpi.data.warp.toWarpSettingsModel
import com.poyka.ripdpi.data.wireguard.AmneziaWgWireProfile
import com.poyka.ripdpi.proto.AppSettings

fun RipDpiProxyUIPreferences.applyToSettings(settings: AppSettings): AppSettings =
    settings
        .toBuilder()
        .apply {
            applyListenAndProtocolPreferences(this@applyToSettings)
            applyDesyncPreferences(this@applyToSettings)
            applyFakePacketPreferences(this@applyToSettings)
            applyParserAndAdaptivePreferences(this@applyToSettings)
            applyQuicAndHostPreferences(this@applyToSettings)
            applyRelayPreferences(this@applyToSettings)
            applyWarpPreferences(this@applyToSettings)
            applyRuntimePreferences(this@applyToSettings)
        }.build()

private fun AppSettings.Builder.applyListenAndProtocolPreferences(preferences: RipDpiProxyUIPreferences) {
    val listen = preferences.listen
    val protocols = preferences.protocols
    setProxyIp(listen.ip)
    setProxyPort(listen.port)
    setMaxConnections(listen.maxConnections)
    setBufferSize(listen.bufferSize)
    setTcpFastOpen(listen.tcpFastOpen)
    setDefaultTtl(if (listen.customTtl) listen.defaultTtl else 0)
    setCustomTtl(listen.customTtl)
    setNoDomain(!protocols.resolveDomains)
    setDesyncHttp(protocols.desyncHttp)
    setDesyncHttps(protocols.desyncHttps)
    setDesyncUdp(protocols.desyncUdp)
    setUdpAssociateEnabled(protocols.udpAssociateEnabled)
}

private fun AppSettings.Builder.applyDesyncPreferences(preferences: RipDpiProxyUIPreferences) {
    val chains = preferences.chains
    setGroupActivationFilterCompat(chains.groupActivationFilter)
    setStrategyChains(
        tcpSteps = chains.tcpSteps,
        udpSteps = chains.udpSteps,
    )
    setDesyncAnyProtocol(chains.anyProtocol)
}

internal fun AppSettings.Builder.applyFakePacketPreferences(
    preferences: RipDpiProxyUIPreferences,
    includeUdp: Boolean = true,
) {
    val fakePackets = preferences.fakePackets
    setFakeTtl(fakePackets.fakeTtl)
    setAdaptiveFakeTtlEnabled(fakePackets.adaptiveFakeTtlEnabled)
    setAdaptiveFakeTtlDelta(fakePackets.adaptiveFakeTtlDelta)
    setAdaptiveFakeTtlMin(fakePackets.adaptiveFakeTtlMin)
    setAdaptiveFakeTtlMax(fakePackets.adaptiveFakeTtlMax)
    setAdaptiveFakeTtlFallback(fakePackets.adaptiveFakeTtlFallback)
    setFakeSni(fakePackets.fakeSni)
    setFakeTlsSource(normalizeFakeTlsSource(fakePackets.fakeTlsSource))
    setFakeTlsSecondaryProfile(fakePackets.fakeTlsSecondaryProfile)
    setFakeTcpTimestampEnabled(fakePackets.fakeTcpTimestampEnabled)
    setFakeTcpTimestampDeltaTicks(fakePackets.fakeTcpTimestampDeltaTicks)
    setHttpFakeProfile(fakePackets.httpFakeProfile)
    setFakeTlsUseOriginal(fakePackets.fakeTlsUseOriginal)
    setFakeTlsRandomize(fakePackets.fakeTlsRandomize)
    setFakeTlsDupSessionId(fakePackets.fakeTlsDupSessionId)
    setFakeTlsPadEncap(fakePackets.fakeTlsPadEncap)
    setFakeTlsSize(fakePackets.fakeTlsSize)
    setFakeTlsSniMode(fakePackets.fakeTlsSniMode)
    setTlsFakeProfile(fakePackets.tlsFakeProfile)
    if (includeUdp) setUdpFakeProfile(fakePackets.udpFakeProfile)
    setFakeOffsetMarker(fakePackets.fakeOffsetMarker)
    setOobData(fakePackets.oobChar.toString())
    setDropSack(fakePackets.dropSack)
    setAdvancedTcpSignatureRequested(fakePackets.md5sig)
    setTlsMinorEnabled(fakePackets.tlsMinorEnabled)
    setTlsMinorValue(fakePackets.tlsMinorValue)
    setWindowClamp(fakePackets.windowClamp ?: 0)
    setWsizeWindow(fakePackets.wsizeWindow ?: 0)
    setWsizeScale(fakePackets.wsizeScale ?: -1)
    setStripTimestamps(fakePackets.stripTimestamps)
    setIpIdMode(normalizeIpIdMode(fakePackets.ipIdMode))
    if (includeUdp) {
        setQuicBindLowPort(fakePackets.quicBindLowPort)
        setQuicMigrateAfterHandshake(fakePackets.quicMigrateAfterHandshake)
    }
    setEntropyMode(entropyModeToProto(fakePackets.entropyMode))
    setEntropyPaddingTargetPermil(fakePackets.entropyPaddingTargetPermil.coerceAtLeast(0))
    setEntropyPaddingMax(fakePackets.entropyPaddingMax.coerceAtLeast(0))
    setShannonEntropyTargetPermil(fakePackets.shannonEntropyTargetPermil.coerceAtLeast(0))
    setTlsFingerprintProfile(normalizeTlsFingerprintProfile(fakePackets.tlsFingerprintProfile))
}

internal fun AppSettings.Builder.applyParserAndAdaptivePreferences(preferences: RipDpiProxyUIPreferences) {
    val parserEvasions = preferences.parserEvasions
    val adaptiveFallback = preferences.adaptiveFallback
    setHostMixedCase(parserEvasions.hostMixedCase)
    setDomainMixedCase(parserEvasions.domainMixedCase)
    setHostRemoveSpaces(parserEvasions.hostRemoveSpaces)
    setHttpMethodEol(parserEvasions.httpMethodEol)
    setHttpMethodSpace(parserEvasions.httpMethodSpace)
    setHttpUnixEol(parserEvasions.httpUnixEol)
    setHttpHostPad(parserEvasions.httpHostPad)
    setHttpHostExtraSpace(parserEvasions.httpHostExtraSpace)
    setHttpHostTab(parserEvasions.httpHostTab)
    setAdaptiveFallbackEnabled(adaptiveFallback.enabled)
    setAdaptiveFallbackTorst(adaptiveFallback.torst)
    setAdaptiveFallbackTlsErr(adaptiveFallback.tlsErr)
    setAdaptiveFallbackHttpRedirect(adaptiveFallback.httpRedirect)
    setAdaptiveFallbackConnectFailure(adaptiveFallback.connectFailure)
    setAdaptiveFallbackAutoSort(adaptiveFallback.autoSort)
    setAdaptiveFallbackCacheTtlSeconds(adaptiveFallback.cacheTtlSeconds)
    setAdaptiveFallbackCachePrefixV4(adaptiveFallback.cachePrefixV4)
    setStrategyEvolution(adaptiveFallback.strategyEvolution)
    setEvolutionEpsilon(adaptiveFallback.evolutionEpsilon.coerceIn(0.0, 1.0))
    setEvolutionExperimentTtlMs(adaptiveFallback.evolutionExperimentTtlMs.coerceAtLeast(0))
    setEvolutionDecayHalfLifeMs(adaptiveFallback.evolutionDecayHalfLifeMs.coerceAtLeast(0))
    setEvolutionCooldownAfterFailures(adaptiveFallback.evolutionCooldownAfterFailures.coerceAtLeast(0))
    setEvolutionCooldownMs(adaptiveFallback.evolutionCooldownMs.coerceAtLeast(0))
}

private fun AppSettings.Builder.applyQuicAndHostPreferences(preferences: RipDpiProxyUIPreferences) {
    applyQuicPreferences(preferences)
    val hosts = preferences.hosts
    setHostsMode(hosts.mode.wireName)
    when (hosts.mode) {
        RipDpiHostsConfig.Mode.Disable -> {
            setHostsBlacklist("")
            setHostsWhitelist("")
        }

        RipDpiHostsConfig.Mode.Blacklist -> {
            setHostsBlacklist(hosts.entries.orEmpty())
            setHostsWhitelist("")
        }

        RipDpiHostsConfig.Mode.Whitelist -> {
            setHostsBlacklist("")
            setHostsWhitelist(hosts.entries.orEmpty())
        }
    }
}

internal fun AppSettings.Builder.applyQuicPreferences(preferences: RipDpiProxyUIPreferences) {
    val quic = preferences.quic
    setQuicInitialMode(quic.initialMode)
    setQuicSupportV1(quic.supportV1)
    setQuicSupportV2(quic.supportV2)
    setQuicFakeProfile(quic.fakeProfile)
    setQuicFakeHost(quic.fakeHost)
}

private fun AppSettings.Builder.applyRelayPreferences(preferences: RipDpiProxyUIPreferences) {
    with(preferences.relay) {
        setRelayEnabled(enabled)
        setRelayKind(kind)
        setRelayProfileId(profileId)
        setRelayOutboundBindIp(outboundBindIp)
        setRelayServer(server)
        setRelayServerPort(serverPort)
        setRelayServerName(serverName)
        setRelayRealityPublicKey(realityPublicKey)
        setRelayRealityShortId(realityShortId)
        setRelayVlessTransport(normalizeRelayVlessTransport(vlessTransport, kind))
        setRelayXhttpPath(xhttpPath)
        setRelayXhttpHost(xhttpHost)
        setRelayXhttpMode(normalizeRelayXhttpMode(xhttpMode))
        setRelayChainEntryServer("")
        setRelayChainEntryPort(DefaultChainHopPort)
        setRelayChainEntryServerName("")
        setRelayChainEntryPublicKey("")
        setRelayChainEntryShortId("")
        setRelayChainEntryProfileId(if (kind == "chain_relay") chainEntryProfileId else "")
        setRelayChainExitServer("")
        setRelayChainExitPort(DefaultChainHopPort)
        setRelayChainExitServerName("")
        setRelayChainExitPublicKey("")
        setRelayChainExitShortId("")
        setRelayChainExitProfileId(if (kind == "chain_relay") chainExitProfileId else "")
        clearRelayChainMiddleProfileIds()
        if (kind == "chain_relay") {
            addAllRelayChainMiddleProfileIds(chainMiddleProfileIds)
        }
        setRelayMasqueUrl(masqueUrl)
        setRelayMasqueUseHttp2Fallback(masqueUseHttp2Fallback)
        setRelayMasqueCloudflareGeohashEnabled(masqueCloudflareGeohashEnabled)
        setRelayLocalSocksHost(localSocksHost)
        setRelayLocalSocksPort(localSocksPort)
        setRelayUdpEnabled(udpEnabled)
        setRelayTcpFallbackEnabled(tcpFallbackEnabled)
    }
}

private fun AppSettings.Builder.applyWarpPreferences(preferences: RipDpiProxyUIPreferences) {
    val warp = preferences.warp
    AmneziaWgWireProfile.requireValid(
        warp.amnezia.wireProfile,
        listOf(warp.amnezia.h1, warp.amnezia.h2, warp.amnezia.h3, warp.amnezia.h4),
        listOf(warp.amnezia.i1, warp.amnezia.i2, warp.amnezia.i3, warp.amnezia.i4, warp.amnezia.i5),
    )
    AmneziaWgWireProfile.requireScalars(
        warp.amnezia.jc,
        warp.amnezia.jmin,
        warp.amnezia.jmax,
        warp.amnezia.s1,
        warp.amnezia.s2,
        warp.amnezia.s3,
        warp.amnezia.s4,
    )
    setWarpEnabled(warp.enabled)
    setWarpRouteMode(warp.routeMode)
    setWarpRouteHosts(warp.routeHosts)
    setWarpBuiltinRulesEnabled(warp.builtInRulesEnabled)
    setWarpEndpointSelectionMode(warp.endpointSelectionMode)
    setWarpManualEndpointHost(warp.manualEndpoint.host)
    setWarpManualEndpointV4(warp.manualEndpoint.ipv4)
    setWarpManualEndpointV6(warp.manualEndpoint.ipv6)
    setWarpManualEndpointPort(warp.manualEndpoint.port)
    setWarpScannerEnabled(warp.scannerEnabled)
    setWarpScannerParallelism(warp.scannerParallelism)
    setWarpScannerMaxRttMs(warp.scannerMaxRttMs)
    setWarpAmneziaPreset(warp.amneziaPreset)
    setWarpAmneziaWireProfile(warp.amnezia.wireProfile)
    setWarpAmneziaI1(warp.amnezia.i1)
    setWarpAmneziaI2(warp.amnezia.i2)
    setWarpAmneziaI3(warp.amnezia.i3)
    setWarpAmneziaI4(warp.amnezia.i4)
    setWarpAmneziaI5(warp.amnezia.i5)
    setWarpAmneziaEnabled(warp.amnezia.enabled)
    setWarpAmneziaJc(warp.amnezia.jc)
    setWarpAmneziaJmin(warp.amnezia.jmin)
    setWarpAmneziaJmax(warp.amnezia.jmax)
    setWarpAmneziaH1(warp.amnezia.h1)
    setWarpAmneziaH2(warp.amnezia.h2)
    setWarpAmneziaH3(warp.amnezia.h3)
    setWarpAmneziaH4(warp.amnezia.h4)
    setWarpAmneziaS1(warp.amnezia.s1)
    setWarpAmneziaS2(warp.amnezia.s2)
    setWarpAmneziaS3(warp.amnezia.s3)
    setWarpAmneziaS4(warp.amnezia.s4)
    setWarpAmneziaEnabled(build().toWarpSettingsModel().amnezia.enabled)
}

private fun AppSettings.Builder.applyRuntimePreferences(preferences: RipDpiProxyUIPreferences) {
    val hostAutolearn = preferences.hostAutolearn
    val wsTunnel = preferences.wsTunnel
    setHostAutolearnEnabled(hostAutolearn.enabled)
    setHostAutolearnPenaltyTtlHours(hostAutolearn.penaltyTtlHours)
    setHostAutolearnMaxHosts(hostAutolearn.maxHosts)
    setWsTunnelEnabled(wsTunnel.enabled)
    setWsTunnelMode(wsTunnel.mode.orEmpty())
    setWsTunnelFakeSni(wsTunnel.fakeSni.orEmpty())
    setWsTunnelAllowInsecureSni(wsTunnel.allowInsecureSni)
}

private const val DefaultChainHopPort = 443
