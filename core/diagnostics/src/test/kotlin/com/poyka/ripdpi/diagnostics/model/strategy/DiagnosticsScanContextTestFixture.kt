package com.poyka.ripdpi.diagnostics.model.strategy

import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.ScanPathMode

internal fun strategyProbeContext(
    settings: com.poyka.ripdpi.proto.AppSettings,
    preferredDnsPath: EncryptedDnsPathCandidate?,
    preferredEdges: Map<String, List<PreferredEdgeCandidate>> = emptyMap(),
): ScanContext {
    val snapshot = FakeDiagnosticsContextProvider().captureContextForTest()
    return ScanContext(
        settings = settings,
        pathMode = ScanPathMode.RAW_PATH,
        networkFingerprint = null,
        preferredDnsPath = preferredDnsPath,
        preferredEdges = preferredEdges,
        networkSnapshot = null,
        serviceMode = Mode.VPN.name,
        contextSnapshot = snapshot,
        approachSnapshot = createStoredApproachSnapshot(diagnosticsTestJson(), settings, null, snapshot),
    )
}
