package com.poyka.ripdpi.diagnostics.evidence.context

import com.poyka.ripdpi.data.network.VpnRouteEvidence
import com.poyka.ripdpi.data.network.VpnRouteEvidenceProvider
import kotlinx.coroutines.flow.MutableStateFlow

internal object UnavailableVpnRouteEvidenceProvider : VpnRouteEvidenceProvider {
    override val changes = MutableStateFlow(0L)

    override fun capture(): VpnRouteEvidence = VpnRouteEvidence()
}
