package com.poyka.ripdpi.diagnostics.domain

import com.poyka.ripdpi.data.DiagnosticsInPathRouteLease
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.domain.ScanPlan
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchTrigger

internal enum class DiagnosticsScanOrigin {
    USER_INITIATED,
    AUTOMATIC_BACKGROUND,
    DNS_CORRECTED_REPROBE,
}

internal data class PreparedDiagnosticsScan(
    val sessionId: String,
    val settings: com.poyka.ripdpi.proto.AppSettings,
    val pathMode: ScanPathMode,
    val intent: DiagnosticsIntent,
    val context: ScanContext,
    val plan: ScanPlan,
    val requestJson: String,
    val scanOrigin: DiagnosticsScanOrigin,
    val includePublicIpInSnapshots: Boolean = scanOrigin != DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
    val launchTrigger: DiagnosticsScanLaunchTrigger?,
    val exposeProgress: Boolean,
    val registerActiveBridge: Boolean,
    val networkFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint?,
    val preferredDnsPath: com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate?,
    val initialSession: ScanSessionEntity,
    val preScanSnapshot: NetworkSnapshotEntity,
    val preScanContext: DiagnosticContextEntity,
    val reprobeForSessionId: String? = null,
    val inPathRouteLease: DiagnosticsInPathRouteLease? = null,
    val localNetworkDeferrals: List<ProbeResult> = emptyList(),
    val networkScope: DiagnosticsNetworkScope? = null,
    val tlsKeylogPath: String? = null,
)
