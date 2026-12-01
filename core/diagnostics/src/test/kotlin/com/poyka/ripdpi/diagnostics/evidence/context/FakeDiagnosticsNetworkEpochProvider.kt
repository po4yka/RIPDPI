package com.poyka.ripdpi.diagnostics.evidence.context

import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpoch
import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider

internal data class FakeDiagnosticsNetworkEpoch(
    val generation: Long = 1,
) : DiagnosticsNetworkEpoch

internal class FakeDiagnosticsNetworkEpochProvider(
    var epoch: DiagnosticsNetworkEpoch? = FakeDiagnosticsNetworkEpoch(),
) : DiagnosticsNetworkEpochProvider {
    override fun capture(): DiagnosticsNetworkEpoch? = epoch
}
