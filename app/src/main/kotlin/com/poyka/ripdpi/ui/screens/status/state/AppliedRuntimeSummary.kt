package com.poyka.ripdpi.ui.screens.status.state

import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.home.applied.confirmedSelectionLabels
import com.poyka.ripdpi.ui.feature.home.applied.confirmedStrategyLabel

internal fun confirmedRuntimeSummary(
    it: AppliedRuntimeConfiguration,
    strings: StringResolver,
): String =
    (
        it.effectiveSelection.confirmedSelectionLabels(strings) +
            listOfNotNull(
                it.dns.confirmedDnsLabel(strings),
                it.strategy.confirmedStrategyLabel(strings),
            )
    ).joinToString(" · ")
