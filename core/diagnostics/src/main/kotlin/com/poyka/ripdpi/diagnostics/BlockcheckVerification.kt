package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.data.DiagnosticsInPathRouteLease
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.probe.isAsciiDnsHost

class BlockcheckVerification(
    domains: List<String>,
    private val network: String,
    lease: DiagnosticsInPathRouteLease,
) {
    private val hosts = domains.distinct()
    private val runtimeId = lease.runtimeId
    private val generation = lease.routeGeneration
    private val revision = lease.issuedRevision

    init {
        require(network.isNotBlank() && hosts.isNotEmpty() && hosts.all(::isAsciiDnsHost))
    }

    internal fun matches(
        key: String?,
        current: DiagnosticsInPathRouteLease?,
    ): Boolean =
        key == network && current != null && current.runtimeId == runtimeId &&
            current.routeGeneration == generation && current.issuedRevision == revision

    internal fun plan(
        template: DiagnosticsIntent,
        mode: ScanPathMode,
    ): DiagnosticsIntent {
        require(mode == ScanPathMode.IN_PATH && template.profileId == "default")
        return DiagnosticsIntent(
            profileId = template.profileId,
            displayName = template.displayName,
            settings = template.settings,
            kind = ScanKind.CONNECTIVITY,
            family = DiagnosticProfileFamily.WEB_CONNECTIVITY,
            regionTag = null,
            executionPolicy = template.executionPolicy,
            packRefs = emptyList(),
            domainTargets = hosts.map { DomainTarget(host = it) },
            dnsTargets = emptyList(),
            tcpTargets = emptyList(),
            quicTargets = emptyList(),
            serviceTargets = emptyList(),
            circumventionTargets = emptyList(),
            throughputTargets = emptyList(),
            whitelistSni = emptyList(),
            telegramTarget = null,
            strategyProbe = null,
            requestedPathMode = mode,
            blockcheckVerification = this,
        )
    }
}
