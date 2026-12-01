package com.poyka.ripdpi.core.preferences.normalization

import com.poyka.ripdpi.core.RipDpiQuicConfig
import com.poyka.ripdpi.data.strategy.QuicFakeProfileDisabled
import com.poyka.ripdpi.data.strategy.QuicInitialModeRouteAndCache
import com.poyka.ripdpi.data.strategy.normalizeQuicFakeHost
import com.poyka.ripdpi.data.strategy.normalizeQuicFakeProfile
import com.poyka.ripdpi.data.strategy.normalizeQuicInitialMode

internal fun normalizeQuicConfig(config: RipDpiQuicConfig): RipDpiQuicConfig =
    config.copy(
        initialMode = normalizeQuicInitialMode(config.initialMode.ifBlank { QuicInitialModeRouteAndCache }),
        fakeProfile = normalizeQuicFakeProfile(config.fakeProfile.ifBlank { QuicFakeProfileDisabled }),
        fakeHost = normalizeQuicFakeHost(config.fakeHost),
    )
