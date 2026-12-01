package com.poyka.ripdpi.data.backup.settings.snapshot

import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownAfterFailures
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionDecayHalfLifeMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionExperimentTtlMs
import com.poyka.ripdpi.data.strategy.entropyModeFromProto
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import kotlinx.serialization.Serializable

@Serializable
internal data class AppSettingsQuicAdaptiveSnapshot(
    val quicInitialMode: String = defaultSettings.quicInitialMode,
    val quicSupportV1: Boolean = defaultSettings.quicSupportV1,
    val quicSupportV2: Boolean = defaultSettings.quicSupportV2,
    val quicFakeProfile: String = defaultSettings.quicFakeProfile,
    val quicFakeHost: String = defaultSettings.quicFakeHost,
    val quicBindLowPort: Boolean = defaultSettings.quicBindLowPort,
    val quicMigrateAfterHandshake: Boolean = defaultSettings.quicMigrateAfterHandshake,
    val hostAutolearnEnabled: Boolean = defaultSettings.hostAutolearnEnabled,
    val hostAutolearnPenaltyTtlHours: Int = defaultSettings.hostAutolearnPenaltyTtlHours,
    val hostAutolearnMaxHosts: Int = defaultSettings.hostAutolearnMaxHosts,
    val networkStrategyMemoryEnabled: Boolean = defaultSettings.networkStrategyMemoryEnabled,
    val strategyEvolution: Boolean = defaultSettings.strategyEvolution,
    val evolutionEpsilon: Double = defaultSettings.evolutionEpsilon,
    val evolutionExperimentTtlMs: Long = DefaultEvolutionExperimentTtlMs,
    val evolutionDecayHalfLifeMs: Long = DefaultEvolutionDecayHalfLifeMs,
    val evolutionCooldownAfterFailures: Int = DefaultEvolutionCooldownAfterFailures,
    val evolutionCooldownMs: Long = DefaultEvolutionCooldownMs,
    val entropyPaddingTargetPermil: Int = defaultSettings.entropyPaddingTargetPermil,
    val entropyPaddingMax: Int = defaultSettings.entropyPaddingMax,
    val entropyMode: String = entropyModeFromProto(defaultSettings.entropyMode),
    val shannonEntropyTargetPermil: Int = defaultSettings.shannonEntropyTargetPermil,
    val tlsFingerprintProfile: String = normalizeTlsFingerprintProfile(defaultSettings.tlsFingerprintProfile),
    val strategyPackChannel: String = defaultSettings.strategyPackChannel,
    val strategyPackPinnedId: String = defaultSettings.strategyPackPinnedId,
    val strategyPackPinnedVersion: String = defaultSettings.strategyPackPinnedVersion,
    val strategyPackRefreshPolicy: String = defaultSettings.strategyPackRefreshPolicy,
    val strategyPackAllowRollbackOverride: Boolean = defaultSettings.strategyPackAllowRollbackOverride,
    val adaptiveFallbackEnabled: Boolean = defaultSettings.adaptiveFallbackEnabled,
    val adaptiveFallbackTorst: Boolean = defaultSettings.adaptiveFallbackTorst,
    val adaptiveFallbackTlsErr: Boolean = defaultSettings.adaptiveFallbackTlsErr,
    val adaptiveFallbackHttpRedirect: Boolean = defaultSettings.adaptiveFallbackHttpRedirect,
    val adaptiveFallbackConnectFailure: Boolean = defaultSettings.adaptiveFallbackConnectFailure,
    val adaptiveFallbackAutoSort: Boolean = defaultSettings.adaptiveFallbackAutoSort,
    val adaptiveFallbackCacheTtlSeconds: Int = defaultSettings.adaptiveFallbackCacheTtlSeconds,
    val adaptiveFallbackCachePrefixV4: Int = defaultSettings.adaptiveFallbackCachePrefixV4,
    val wsTunnelEnabled: Boolean = defaultSettings.wsTunnelEnabled,
    val wsTunnelMode: String = defaultSettings.wsTunnelMode,
    val wsTunnelFakeSni: String = defaultSettings.wsTunnelFakeSni,
    val wsTunnelAllowInsecureSni: Boolean = defaultSettings.wsTunnelAllowInsecureSni,
    val wsTunnelWorkerUrl: String = defaultSettings.wsTunnelWorkerUrl,
    val wsTunnelWorkerCredentialRef: String = defaultSettings.wsTunnelWorkerCredentialRef,
)
