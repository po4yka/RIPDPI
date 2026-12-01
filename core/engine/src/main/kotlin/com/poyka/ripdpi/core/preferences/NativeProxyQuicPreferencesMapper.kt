package com.poyka.ripdpi.core.preferences

import com.poyka.ripdpi.core.RipDpiQuicConfig
import com.poyka.ripdpi.data.strategy.effectiveQuicFakeHost
import com.poyka.ripdpi.data.strategy.effectiveQuicFakeProfile
import com.poyka.ripdpi.data.strategy.effectiveQuicInitialMode
import com.poyka.ripdpi.data.strategy.effectiveQuicSupportV1
import com.poyka.ripdpi.data.strategy.effectiveQuicSupportV2
import com.poyka.ripdpi.proto.AppSettings

internal fun buildQuicConfig(settings: AppSettings): RipDpiQuicConfig =
    RipDpiQuicConfig(
        initialMode = settings.effectiveQuicInitialMode(),
        supportV1 = settings.effectiveQuicSupportV1(),
        supportV2 = settings.effectiveQuicSupportV2(),
        fakeProfile = settings.effectiveQuicFakeProfile(),
        fakeHost = settings.effectiveQuicFakeHost(),
    )
