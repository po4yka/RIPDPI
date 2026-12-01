package com.poyka.ripdpi.ui.screens.status

import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration
import com.poyka.ripdpi.platform.StringResolver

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
