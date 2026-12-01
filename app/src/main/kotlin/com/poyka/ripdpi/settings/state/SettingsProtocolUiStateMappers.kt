package com.poyka.ripdpi.settings.state

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingMax
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingTargetPermil
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownAfterFailures
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionDecayHalfLifeMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionEpsilon
import com.poyka.ripdpi.data.strategy.DefaultEvolutionExperimentTtlMs
import com.poyka.ripdpi.data.strategy.DefaultShannonEntropyTargetPermil
import com.poyka.ripdpi.data.strategy.effectiveQuicFakeHost
import com.poyka.ripdpi.data.strategy.effectiveQuicFakeProfile
import com.poyka.ripdpi.data.strategy.effectiveQuicInitialMode
import com.poyka.ripdpi.data.strategy.effectiveQuicSupportV1
import com.poyka.ripdpi.data.strategy.effectiveQuicSupportV2
import com.poyka.ripdpi.data.strategy.entropyModeFromProto
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import com.poyka.ripdpi.data.strategy.toAdaptiveFallbackSettingsModel
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.screens.settings.AdaptiveFallbackUiState
import com.poyka.ripdpi.ui.screens.settings.DetectionResistanceUiState
import com.poyka.ripdpi.ui.screens.settings.HttpParserUiState
import com.poyka.ripdpi.ui.screens.settings.QuicUiState

internal fun AppSettings.buildQuicUiState(): QuicUiState =
    QuicUiState(
        quicInitialMode = effectiveQuicInitialMode(),
        quicSupportV1 = effectiveQuicSupportV1(),
        quicSupportV2 = effectiveQuicSupportV2(),
        quicFakeProfile = effectiveQuicFakeProfile(),
        quicFakeHost = effectiveQuicFakeHost(),
    )

internal fun AppSettings.buildDetectionResistanceUiState(): DetectionResistanceUiState =
    DetectionResistanceUiState(
        quicBindLowPort = quicBindLowPort,
        quicMigrateAfterHandshake = quicMigrateAfterHandshake,
        strategyEvolution = strategyEvolution,
        evolutionEpsilon = evolutionEpsilon.takeIf { it in 0.0..1.0 } ?: DefaultEvolutionEpsilon,
        evolutionExperimentTtlMs = evolutionExperimentTtlMs.takeIf { it > 0 } ?: DefaultEvolutionExperimentTtlMs,
        evolutionDecayHalfLifeMs = evolutionDecayHalfLifeMs.takeIf { it > 0 } ?: DefaultEvolutionDecayHalfLifeMs,
        evolutionCooldownAfterFailures =
            evolutionCooldownAfterFailures.takeIf { it > 0 } ?: DefaultEvolutionCooldownAfterFailures,
        evolutionCooldownMs = evolutionCooldownMs.takeIf { it > 0 } ?: DefaultEvolutionCooldownMs,
        tlsFingerprintProfile = normalizeTlsFingerprintProfile(tlsFingerprintProfile),
        entropyMode = entropyModeFromProto(entropyMode),
        entropyPaddingTargetPermil = entropyPaddingTargetPermil.takeIf { it > 0 } ?: DefaultEntropyPaddingTargetPermil,
        entropyPaddingMax = entropyPaddingMax.takeIf { it > 0 } ?: DefaultEntropyPaddingMax,
        shannonEntropyTargetPermil =
            shannonEntropyTargetPermil.takeIf { it > 0 } ?: DefaultShannonEntropyTargetPermil,
    )

internal fun AppSettings.buildHttpParserUiState(): HttpParserUiState =
    HttpParserUiState(
        hostMixedCase = hostMixedCase,
        domainMixedCase = domainMixedCase,
        hostRemoveSpaces = hostRemoveSpaces,
        httpHostPad = httpHostPad,
        httpMethodEol = httpMethodEol,
        httpUnixEol = httpUnixEol,
        httpMethodSpace = httpMethodSpace,
        httpHostExtraSpace = httpHostExtraSpace,
        httpHostTab = httpHostTab,
    )

internal fun AppSettings.buildAdaptiveFallbackUiState(
    proxyTelemetry: NativeRuntimeSnapshot,
    runtimeOverrideRememberedPolicy: Boolean,
): AdaptiveFallbackUiState {
    val adaptive = toAdaptiveFallbackSettingsModel()
    return AdaptiveFallbackUiState(
        enabled = adaptive.enabled,
        torst = adaptive.torst,
        tlsErr = adaptive.tlsErr,
        httpRedirect = adaptive.httpRedirect,
        connectFailure = adaptive.connectFailure,
        autoSort = adaptive.autoSort,
        cacheTtlSeconds = adaptive.cacheTtlSeconds,
        cachePrefixV4 = adaptive.cachePrefixV4,
        runtimeOverrideActive = proxyTelemetry.adaptiveOverrideActive,
        runtimeOverrideRememberedPolicy = proxyTelemetry.adaptiveOverrideActive && runtimeOverrideRememberedPolicy,
        runtimeRouteGroup = proxyTelemetry.lastRouteGroup,
        runtimeTriggerMask = proxyTelemetry.adaptiveTriggerMask,
        runtimeLastTrigger = proxyTelemetry.adaptiveLastTrigger,
        runtimeOverrideReason = proxyTelemetry.adaptiveOverrideReason,
    )
}
