package com.poyka.ripdpi.core.preferences.normalization

import com.poyka.ripdpi.core.RipDpiFakePacketConfig
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingMax
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingTargetPermil
import com.poyka.ripdpi.data.strategy.DefaultFakeOffsetMarker
import com.poyka.ripdpi.data.strategy.DefaultFakeSni
import com.poyka.ripdpi.data.strategy.DefaultShannonEntropyTargetPermil
import com.poyka.ripdpi.data.strategy.FakePayloadProfileCompatDefault
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.normalizeAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.normalizeAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.normalizeAdaptiveFakeTtlMax
import com.poyka.ripdpi.data.strategy.normalizeAdaptiveFakeTtlMin
import com.poyka.ripdpi.data.strategy.normalizeEntropyMode
import com.poyka.ripdpi.data.strategy.normalizeFakeSni
import com.poyka.ripdpi.data.strategy.normalizeFakeTlsSniMode
import com.poyka.ripdpi.data.strategy.normalizeFakeTlsSource
import com.poyka.ripdpi.data.strategy.normalizeHttpFakeProfile
import com.poyka.ripdpi.data.strategy.normalizeIpIdMode
import com.poyka.ripdpi.data.strategy.normalizeOffsetExpression
import com.poyka.ripdpi.data.strategy.normalizeTlsFakeProfile
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import com.poyka.ripdpi.data.strategy.normalizeUdpFakeProfile

private const val WsizeScaleMin = -1
private const val WsizeScaleMax = 14

internal fun normalizeFakePacketConfig(config: RipDpiFakePacketConfig): RipDpiFakePacketConfig {
    val normalizedAdaptiveFakeTtlMin = normalizeAdaptiveFakeTtlMin(config.adaptiveFakeTtlMin)
    return config.copy(
        adaptiveFakeTtlDelta = normalizeAdaptiveFakeTtlDelta(config.adaptiveFakeTtlDelta),
        adaptiveFakeTtlMin = normalizedAdaptiveFakeTtlMin,
        adaptiveFakeTtlMax = normalizeAdaptiveFakeTtlMax(config.adaptiveFakeTtlMax, normalizedAdaptiveFakeTtlMin),
        adaptiveFakeTtlFallback =
            normalizeAdaptiveFakeTtlFallback(
                config.adaptiveFakeTtlFallback,
                config.fakeTtl.takeIf { it > 0 } ?: DefaultAdaptiveFakeTtlFallback,
            ),
        fakeSni = normalizeFakeSni(config.fakeSni).ifEmpty { DefaultFakeSni },
        httpFakeProfile = normalizeHttpFakeProfile(config.httpFakeProfile.ifBlank { FakePayloadProfileCompatDefault }),
        fakeTlsSource = normalizeFakeTlsSource(config.fakeTlsSource),
        fakeTlsSecondaryProfile =
            config.fakeTlsSecondaryProfile
                .trim()
                .takeIf(String::isNotEmpty)
                ?.let(::normalizeTlsFakeProfile)
                .orEmpty(),
        fakeTlsSniMode = normalizeFakeTlsSniMode(config.fakeTlsSniMode),
        tlsFakeProfile = normalizeTlsFakeProfile(config.tlsFakeProfile.ifBlank { FakePayloadProfileCompatDefault }),
        udpFakeProfile = normalizeUdpFakeProfile(config.udpFakeProfile.ifBlank { FakePayloadProfileCompatDefault }),
        fakeOffsetMarker = normalizeOffsetExpression(config.fakeOffsetMarker, DefaultFakeOffsetMarker),
        windowClamp = config.windowClamp?.takeIf { it > 0 },
        wsizeWindow = config.wsizeWindow?.takeIf { it > 0 },
        wsizeScale = config.wsizeScale?.takeIf { it in WsizeScaleMin..WsizeScaleMax },
        stripTimestamps = config.stripTimestamps,
        ipIdMode = normalizeIpIdMode(config.ipIdMode),
        quicBindLowPort = config.quicBindLowPort,
        quicMigrateAfterHandshake = config.quicMigrateAfterHandshake,
        entropyMode = normalizeEntropyMode(config.entropyMode),
        entropyPaddingTargetPermil =
            config.entropyPaddingTargetPermil.takeIf { it > 0 } ?: DefaultEntropyPaddingTargetPermil,
        entropyPaddingMax = config.entropyPaddingMax.takeIf { it > 0 } ?: DefaultEntropyPaddingMax,
        shannonEntropyTargetPermil =
            config.shannonEntropyTargetPermil.takeIf { it > 0 } ?: DefaultShannonEntropyTargetPermil,
        tlsFingerprintProfile =
            normalizeTlsFingerprintProfile(
                config.tlsFingerprintProfile.ifBlank {
                    TlsFingerprintProfileChromeStable
                },
            ),
    )
}
