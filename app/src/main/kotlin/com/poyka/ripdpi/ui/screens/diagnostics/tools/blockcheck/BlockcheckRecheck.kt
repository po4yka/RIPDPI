package com.poyka.ripdpi.ui.screens.diagnostics.tools.blockcheck

import com.poyka.ripdpi.data.DiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.data.InPathRouteLeaseAcquisition
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject

private const val VerificationTimeoutMillis = 90_000L

interface BlockcheckRecheck {
    suspend fun network(): String?

    suspend fun verify(
        domains: List<String>,
        network: String,
    ): Boolean
}

class ActiveBlockcheckRecheck
    @Inject
    constructor(
        private val scans: DiagnosticsScanController,
        private val timeline: DiagnosticsTimelineSource,
        private val runtime: DiagnosticsRuntimeCoordinator,
        private val service: ServiceStateStore,
        private val fingerprints: NetworkFingerprintProvider,
    ) : BlockcheckRecheck {
        override suspend fun network(): String? = withContext(Dispatchers.IO) { fingerprints.capture()?.scopeKey() }

        override suspend fun verify(
            domains: List<String>,
            network: String,
        ): Boolean {
            if (service.status.value != (AppStatus.Running to Mode.VPN) || network != this.network()) return false
            val route = runtime.acquireInPathRouteLease() as? InPathRouteLeaseAcquisition.Acquired ?: return false
            val owner = UUID.randomUUID().toString()
            return try {
                withTimeoutOrNull(VerificationTimeoutMillis) {
                    val start =
                        scans.startScanOwnedBy(
                            ownerId = owner,
                            pathMode = ScanPathMode.IN_PATH,
                            selectedProfileId = "default",
                            targetOverrides =
                                DiagnosticsScanTargetOverrides(
                                    domainTargets = domains.map { DomainTarget(host = it) },
                                    serviceTargets = emptyList(),
                                    circumventionTargets = emptyList(),
                                ),
                        )
                    if (start !is DiagnosticsManualScanStartResult.Started) return@withTimeoutOrNull false
                    val session =
                        timeline.sessions
                            .mapNotNull { rows ->
                                rows.firstOrNull { it.id == start.sessionId && it.finishedAt != null }
                            }.first()
                    session.confirmsReachability(domains, network) &&
                        network == this@ActiveBlockcheckRecheck.network() &&
                        runtime.validateInPathRouteLease(route.lease) == null
                } == true
            } finally {
                withContext(NonCancellable) { scans.releaseSessionsOwnedBy(owner) }
            }
        }
    }

internal fun DiagnosticScanSession.confirmsReachability(
    domains: List<String>,
    network: String,
): Boolean {
    val evidence = report ?: return false
    val observations = evidence.results.filter { it.probeType == "domain_reachability" }
    return status == "completed" && finishedAt != null && networkScopeKey == network &&
        pathMode == ScanPathMode.IN_PATH.name && serviceMode == Mode.VPN.name &&
        evidence.completionKind == ScanCompletionKind.NORMAL && evidence.terminationReason == null &&
        domains.isNotEmpty() &&
        domains.all { domain ->
            val rows = observations.filter { it.target.equals(domain, ignoreCase = true) }
            rows.isNotEmpty() && rows.all { it.outcome == "tls_ok" }
        }
}
