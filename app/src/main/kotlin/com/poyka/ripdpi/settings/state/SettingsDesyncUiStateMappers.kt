package com.poyka.ripdpi.settings.state

import com.poyka.ripdpi.data.advancedTcpSignatureRequested
import com.poyka.ripdpi.data.strategy.DefaultFakeSni
import com.poyka.ripdpi.data.strategy.DefaultTlsRandRecFragmentCount
import com.poyka.ripdpi.data.strategy.DefaultTlsRandRecMaxFragmentSize
import com.poyka.ripdpi.data.strategy.DefaultTlsRandRecMinFragmentSize
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.UdpChainStepKind
import com.poyka.ripdpi.data.strategy.UdpChainStepModel
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlMax
import com.poyka.ripdpi.data.strategy.effectiveAdaptiveFakeTtlMin
import com.poyka.ripdpi.data.strategy.effectiveFakeOffsetMarker
import com.poyka.ripdpi.data.strategy.effectiveFakeTlsSniMode
import com.poyka.ripdpi.data.strategy.effectiveGroupActivationFilter
import com.poyka.ripdpi.data.strategy.effectiveHttpFakeProfile
import com.poyka.ripdpi.data.strategy.effectiveIpIdMode
import com.poyka.ripdpi.data.strategy.effectiveSplitMarker
import com.poyka.ripdpi.data.strategy.effectiveTcpChainSteps
import com.poyka.ripdpi.data.strategy.effectiveTlsFakeProfile
import com.poyka.ripdpi.data.strategy.effectiveTlsRecordMarker
import com.poyka.ripdpi.data.strategy.effectiveUdpChainSteps
import com.poyka.ripdpi.data.strategy.effectiveUdpFakeProfile
import com.poyka.ripdpi.data.strategy.formatChainSummary
import com.poyka.ripdpi.data.strategy.formatStrategyChainDsl
import com.poyka.ripdpi.data.strategy.isTlsPrelude
import com.poyka.ripdpi.data.strategy.normalizeTlsFakeProfile
import com.poyka.ripdpi.data.strategy.primaryDesyncMethod
import com.poyka.ripdpi.data.strategy.primaryTcpChainStep
import com.poyka.ripdpi.data.strategy.tlsPreludeTcpChainStep
import com.poyka.ripdpi.data.strategy.usesSeqOverlapFakeProfile
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.screens.settings.DesyncCoreUiState
import com.poyka.ripdpi.ui.screens.settings.FakeTransportUiState
import com.poyka.ripdpi.ui.screens.settings.TlsPreludeUiState
import kotlinx.collections.immutable.toImmutableList

internal data class ChainAnalysisResult(
    val tcpChainSteps: List<TcpChainStepModel>,
    val udpChainSteps: List<UdpChainStepModel>,
    val tlsPreludeSteps: List<TcpChainStepModel>,
    val primaryTcpStep: TcpChainStepModel?,
    val tlsRecStep: TcpChainStepModel?,
    val normalizedDesyncMethod: String,
    val desyncEnabled: Boolean,
    val isFake: Boolean,
    val usesFakeTransport: Boolean,
    val usesSeqOverlapFakeProfile: Boolean,
    val hasHostFake: Boolean,
    val hasDisoob: Boolean,
    val isOob: Boolean,
    val desyncHttpEnabled: Boolean,
    val desyncHttpsEnabled: Boolean,
    val desyncUdpEnabled: Boolean,
    val tlsRecEnabled: Boolean,
)

internal fun AppSettings.analyzeChainFlags(): ChainAnalysisResult {
    val tcpChainSteps = effectiveTcpChainSteps()
    val udpChainSteps = effectiveUdpChainSteps()
    val tlsPreludeSteps = tcpChainSteps.filter { it.kind.isTlsPrelude }
    val primaryTcpStep = primaryTcpChainStep(tcpChainSteps)
    val tlsRecStep = tlsPreludeTcpChainStep(tcpChainSteps)
    val normalizedDesyncMethod = primaryDesyncMethod(tcpChainSteps).ifEmpty { "none" }
    val desyncEnabled = primaryTcpStep != null
    val isFake =
        tcpChainSteps.any {
            it.kind == TcpChainStepKind.Fake ||
                it.kind == TcpChainStepKind.FakeSplit ||
                it.kind == TcpChainStepKind.FakeDisorder
        }
    val usesFakeTransport =
        tcpChainSteps.any {
            it.kind == TcpChainStepKind.Fake ||
                it.kind == TcpChainStepKind.FakeSplit ||
                it.kind == TcpChainStepKind.FakeDisorder ||
                it.kind == TcpChainStepKind.HostFake
        }
    val desyncAllUnchecked = !desyncHttp && !desyncHttps && !desyncUdp
    val desyncHttpEnabled = desyncAllUnchecked || desyncHttp
    val desyncHttpsEnabled = desyncAllUnchecked || desyncHttps
    val desyncUdpEnabled = desyncAllUnchecked || desyncUdp
    return ChainAnalysisResult(
        tcpChainSteps = tcpChainSteps,
        udpChainSteps = udpChainSteps,
        tlsPreludeSteps = tlsPreludeSteps,
        primaryTcpStep = primaryTcpStep,
        tlsRecStep = tlsRecStep,
        normalizedDesyncMethod = normalizedDesyncMethod,
        desyncEnabled = desyncEnabled,
        isFake = isFake,
        usesFakeTransport = usesFakeTransport,
        usesSeqOverlapFakeProfile = tcpChainSteps.any { it.usesSeqOverlapFakeProfile() },
        hasHostFake = tcpChainSteps.any { it.kind == TcpChainStepKind.HostFake },
        hasDisoob = tcpChainSteps.any { it.kind == TcpChainStepKind.Disoob },
        isOob = tcpChainSteps.any { it.kind == TcpChainStepKind.Oob || it.kind == TcpChainStepKind.Disoob },
        desyncHttpEnabled = desyncHttpEnabled,
        desyncHttpsEnabled = desyncHttpsEnabled,
        desyncUdpEnabled = desyncUdpEnabled,
        tlsRecEnabled = desyncHttpsEnabled && tlsRecStep != null,
    )
}

internal fun AppSettings.buildDesyncUiState(chain: ChainAnalysisResult): DesyncCoreUiState =
    DesyncCoreUiState(
        desyncMethod = chain.normalizedDesyncMethod,
        tcpChainSteps = chain.tcpChainSteps.toImmutableList(),
        udpChainSteps = chain.udpChainSteps.toImmutableList(),
        groupActivationFilter = effectiveGroupActivationFilter(),
        chainSummary = formatChainSummary(chain.tcpChainSteps, chain.udpChainSteps),
        chainDsl = formatStrategyChainDsl(chain.tcpChainSteps, chain.udpChainSteps),
        splitMarker = chain.primaryTcpStep?.marker ?: effectiveSplitMarker(),
        udpFakeCount =
            chain.udpChainSteps
                .filter { it.kind == UdpChainStepKind.FakeBurst }
                .sumOf { it.count.coerceAtLeast(0) },
        defaultTtl = defaultTtl,
        customTtl = customTtl,
    )

internal fun AppSettings.buildFakeUiState(): FakeTransportUiState =
    FakeTransportUiState(
        fakeTtl = fakeTtl.takeIf { it > 0 } ?: 8,
        adaptiveFakeTtlEnabled = adaptiveFakeTtlEnabled,
        adaptiveFakeTtlDelta = effectiveAdaptiveFakeTtlDelta(),
        adaptiveFakeTtlMin = effectiveAdaptiveFakeTtlMin(),
        adaptiveFakeTtlMax = effectiveAdaptiveFakeTtlMax(),
        adaptiveFakeTtlFallback = effectiveAdaptiveFakeTtlFallback(),
        fakeSni = fakeSni.ifEmpty { DefaultFakeSni },
        fakeOffsetMarker = effectiveFakeOffsetMarker(),
        httpFakeProfile = effectiveHttpFakeProfile(),
        fakeTlsUseOriginal = fakeTlsUseOriginal,
        fakeTlsRandomize = fakeTlsRandomize,
        fakeTlsDupSessionId = fakeTlsDupSessionId,
        fakeTlsPadEncap = fakeTlsPadEncap,
        fakeTlsSize = fakeTlsSize,
        fakeTlsSniMode = effectiveFakeTlsSniMode(),
        tlsFakeProfile = effectiveTlsFakeProfile(),
        fakeTlsSecondaryProfile = effectiveTlsSecondaryFakeProfile(),
        udpFakeProfile = effectiveUdpFakeProfile(),
        oobData = oobData.ifEmpty { "a" },
        dropSack = dropSack,
        md5sig = advancedTcpSignatureRequested(),
        tlsMinorEnabled = tlsMinorEnabled,
        tlsMinorValue = tlsMinorValue,
        ipIdMode = effectiveIpIdMode(),
    )

internal fun AppSettings.buildTlsPreludeUiState(chain: ChainAnalysisResult): TlsPreludeUiState =
    TlsPreludeUiState(
        tlsrecEnabled = chain.tlsRecStep != null,
        tlsrecMarker = chain.tlsRecStep?.marker ?: effectiveTlsRecordMarker(),
        tlsPreludeMode = chain.tlsRecStep?.kind?.wireName ?: "disabled",
        tlsPreludeStepCount = chain.tlsPreludeSteps.size,
        tlsRandRecFragmentCount =
            chain.tlsRecStep?.fragmentCount?.takeIf { it > 0 }
                ?: DefaultTlsRandRecFragmentCount,
        tlsRandRecMinFragmentSize =
            chain.tlsRecStep?.minFragmentSize?.takeIf { it > 0 }
                ?: DefaultTlsRandRecMinFragmentSize,
        tlsRandRecMaxFragmentSize =
            chain.tlsRecStep?.maxFragmentSize?.takeIf { it > 0 }
                ?: DefaultTlsRandRecMaxFragmentSize,
    )

// An unknown stored id means "no secondary profile", unlike the primary profile's compat default.
private fun AppSettings.effectiveTlsSecondaryFakeProfile(): String {
    val id = fakeTlsSecondaryProfile.trim().lowercase()
    return id.takeIf { it.isNotEmpty() && normalizeTlsFakeProfile(it) == it } ?: ""
}
