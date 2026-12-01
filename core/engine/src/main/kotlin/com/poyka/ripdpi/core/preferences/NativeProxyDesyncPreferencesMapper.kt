package com.poyka.ripdpi.core.preferences

import com.poyka.ripdpi.core.RipDpiAdaptiveFallbackConfig
import com.poyka.ripdpi.core.RipDpiChainConfig
import com.poyka.ripdpi.core.RipDpiFakePacketConfig
import com.poyka.ripdpi.core.RipDpiParserEvasionConfig
import com.poyka.ripdpi.core.codec.PacketBackendWire
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingMax
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingTargetPermil
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownAfterFailures
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionDecayHalfLifeMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionEpsilon
import com.poyka.ripdpi.data.strategy.DefaultEvolutionExperimentTtlMs
import com.poyka.ripdpi.data.strategy.DefaultFakeSni
import com.poyka.ripdpi.data.strategy.DefaultShannonEntropyTargetPermil
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlMax
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlMin
import com.poyka.ripdpi.data.strategy.effectiveFakeOffsetMarker
import com.poyka.ripdpi.data.strategy.effectiveFakeTlsSniMode
import com.poyka.ripdpi.data.strategy.effectiveGroupActivationFilter
import com.poyka.ripdpi.data.strategy.effectiveHttpFakeProfile
import com.poyka.ripdpi.data.strategy.effectiveIpIdMode
import com.poyka.ripdpi.data.strategy.effectiveTcpChainSteps
import com.poyka.ripdpi.data.strategy.effectiveTlsFakeProfile
import com.poyka.ripdpi.data.strategy.effectiveUdpChainSteps
import com.poyka.ripdpi.data.strategy.effectiveUdpFakeProfile
import com.poyka.ripdpi.data.strategy.entropyModeFromProto
import com.poyka.ripdpi.data.strategy.isValidOobData
import com.poyka.ripdpi.data.strategy.normalizeFakeTlsSource
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import com.poyka.ripdpi.data.strategy.toAdaptiveFallbackSettingsModel
import com.poyka.ripdpi.proto.AppSettings

internal fun buildChainConfig(settings: AppSettings): RipDpiChainConfig =
    RipDpiChainConfig(
        groupActivationFilter = settings.effectiveGroupActivationFilter(),
        tcpSteps = settings.effectiveTcpChainSteps(),
        udpSteps = settings.effectiveUdpChainSteps(),
        anyProtocol = settings.desyncAnyProtocol,
    )

@Suppress("LongMethod")
internal fun buildFakePacketConfig(settings: AppSettings): RipDpiFakePacketConfig =
    RipDpiFakePacketConfig(
        fakeTtl = settings.fakeTtl.takeIf { it > 0 } ?: 8,
        adaptiveFakeTtlEnabled = settings.adaptiveFakeTtlEnabled,
        adaptiveFakeTtlDelta = settings.effectiveAdaptiveFakeTtlDelta(),
        adaptiveFakeTtlMin = settings.effectiveAdaptiveFakeTtlMin(),
        adaptiveFakeTtlMax = settings.effectiveAdaptiveFakeTtlMax(),
        adaptiveFakeTtlFallback = settings.effectiveAdaptiveFakeTtlFallback(),
        fakeSni = settings.fakeSni.ifEmpty { DefaultFakeSni },
        httpFakeProfile = settings.effectiveHttpFakeProfile(),
        fakeTlsSource = normalizeFakeTlsSource(settings.fakeTlsSource),
        fakeTlsSecondaryProfile = settings.fakeTlsSecondaryProfile,
        fakeTcpTimestampEnabled = settings.fakeTcpTimestampEnabled,
        fakeTcpTimestampDeltaTicks = settings.fakeTcpTimestampDeltaTicks,
        fakeTlsUseOriginal = settings.fakeTlsUseOriginal,
        fakeTlsRandomize = settings.fakeTlsRandomize,
        fakeTlsDupSessionId = settings.fakeTlsDupSessionId,
        fakeTlsPadEncap = settings.fakeTlsPadEncap,
        fakeTlsSize = settings.fakeTlsSize,
        fakeTlsSniMode = settings.effectiveFakeTlsSniMode(),
        tlsFakeProfile = settings.effectiveTlsFakeProfile(),
        udpFakeProfile = settings.effectiveUdpFakeProfile(),
        fakeOffsetMarker = settings.effectiveFakeOffsetMarker(),
        oobChar = oobDataChar(settings.oobData),
        dropSack = settings.dropSack,
        // Root-gated: never request TCP_MD5SIG unless root mode is enabled.
        md5sig = PacketBackendWire.md5SignatureEnabled(settings),
        tlsMinorEnabled = settings.tlsMinorEnabled,
        tlsMinorValue = settings.tlsMinorValue,
        windowClamp = settings.windowClamp.takeIf { it > 0 },
        wsizeWindow = settings.wsizeWindow.takeIf { it > 0 },
        wsizeScale = settings.wsizeScale.takeIf { it >= -1 },
        stripTimestamps = settings.stripTimestamps,
        ipIdMode = settings.effectiveIpIdMode(),
        quicBindLowPort = settings.quicBindLowPort,
        quicMigrateAfterHandshake = settings.quicMigrateAfterHandshake,
        entropyMode = entropyModeFromProto(settings.entropyMode),
        entropyPaddingTargetPermil =
            settings.entropyPaddingTargetPermil.takeIf { it > 0 } ?: DefaultEntropyPaddingTargetPermil,
        entropyPaddingMax = settings.entropyPaddingMax.takeIf { it > 0 } ?: DefaultEntropyPaddingMax,
        shannonEntropyTargetPermil =
            settings.shannonEntropyTargetPermil.takeIf { it > 0 } ?: DefaultShannonEntropyTargetPermil,
        tlsFingerprintProfile = normalizeTlsFingerprintProfile(settings.tlsFingerprintProfile),
    )

// A value saved before byte validation must not block every service start; the settings field marks it invalid.
private fun oobDataChar(value: String): Char = value.takeIf(::isValidOobData)?.firstOrNull() ?: 'a'

internal fun buildAdaptiveFallbackConfig(settings: AppSettings): RipDpiAdaptiveFallbackConfig {
    val adaptive = settings.toAdaptiveFallbackSettingsModel()
    return RipDpiAdaptiveFallbackConfig(
        enabled = adaptive.enabled,
        torst = adaptive.torst,
        tlsErr = adaptive.tlsErr,
        httpRedirect = adaptive.httpRedirect,
        connectFailure = adaptive.connectFailure,
        autoSort = adaptive.autoSort,
        cacheTtlSeconds = adaptive.cacheTtlSeconds,
        cachePrefixV4 = adaptive.cachePrefixV4,
        strategyEvolution = settings.strategyEvolution,
        evolutionEpsilon = settings.evolutionEpsilon.takeIf { it in 0.0..1.0 } ?: DefaultEvolutionEpsilon,
        evolutionExperimentTtlMs =
            settings.evolutionExperimentTtlMs.takeIf { it > 0 } ?: DefaultEvolutionExperimentTtlMs,
        evolutionDecayHalfLifeMs =
            settings.evolutionDecayHalfLifeMs.takeIf { it > 0 } ?: DefaultEvolutionDecayHalfLifeMs,
        evolutionCooldownAfterFailures =
            settings.evolutionCooldownAfterFailures.takeIf { it > 0 } ?: DefaultEvolutionCooldownAfterFailures,
        evolutionCooldownMs = settings.evolutionCooldownMs.takeIf { it > 0 } ?: DefaultEvolutionCooldownMs,
    )
}

internal fun buildParserEvasionConfig(settings: AppSettings): RipDpiParserEvasionConfig =
    RipDpiParserEvasionConfig(
        hostMixedCase = settings.hostMixedCase,
        domainMixedCase = settings.domainMixedCase,
        hostRemoveSpaces = settings.hostRemoveSpaces,
        httpMethodEol = settings.httpMethodEol,
        httpMethodSpace = settings.httpMethodSpace,
        httpUnixEol = settings.httpUnixEol,
        httpHostPad = settings.httpHostPad,
        httpHostExtraSpace = settings.httpHostExtraSpace,
        httpHostTab = settings.httpHostTab,
    )
