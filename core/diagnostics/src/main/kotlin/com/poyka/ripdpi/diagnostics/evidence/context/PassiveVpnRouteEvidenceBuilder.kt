package com.poyka.ripdpi.diagnostics.evidence.context

import com.poyka.ripdpi.data.network.NetworkPathAssociationActiveDefault
import com.poyka.ripdpi.data.network.VpnRouteCallbackState
import com.poyka.ripdpi.data.network.VpnRouteConsistency
import com.poyka.ripdpi.data.network.VpnRouteEvidence
import com.poyka.ripdpi.data.network.VpnRouteLifecycleState
import com.poyka.ripdpi.data.network.VpnRouteOwnerVerification
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence

internal enum class PassiveVpnRouteEvidenceDisposition {
    CAPTURED,
    NOT_VPN_MODE,
    STALE_GENERATION,
    INCOMPLETE_EVIDENCE,
    INELIGIBLE_LIFECYCLE,
    STALE_FORWARDING_GENERATION,
}

internal data class PassiveVpnRouteEvidence(
    val runId: String,
    val disposition: PassiveVpnRouteEvidenceDisposition,
    val pathValidation: NetworkPathValidationEvidence,
    val routeAxis: String,
    val forwardingAxis: String,
)

internal class PassiveVpnRouteEvidenceBuilder {
    fun build(
        runId: String,
        serviceStatus: Pair<AppStatus, Mode>,
        currentGeneration: Long?,
        vpnRouteEvidence: VpnRouteEvidence,
    ): PassiveVpnRouteEvidence {
        val disposition = evidenceDisposition(serviceStatus, currentGeneration, vpnRouteEvidence)
        val snapshot = vpnRouteEvidence.toDiagnosticsSnapshot()
        return PassiveVpnRouteEvidence(
            runId = runId,
            disposition = disposition,
            pathValidation =
                NetworkPathValidationEvidence(
                    captureStatus =
                        if (disposition == PassiveVpnRouteEvidenceDisposition.CAPTURED) {
                            "captured"
                        } else {
                            "rejected"
                        },
                    vpnAssociation = NetworkPathAssociationActiveDefault,
                    vpnPresent = vpnRouteEvidence.vpnPresent,
                    vpnInternet = vpnRouteEvidence.hasInternet,
                    vpnValidated = vpnRouteEvidence.validated,
                    vpnCaptivePortal = vpnRouteEvidence.captivePortal,
                    vpnRouteEvidence = snapshot,
                ),
            routeAxis = snapshot.routeConsistency,
            forwardingAxis = snapshot.forwardingOutcome,
        )
    }

    private fun evidenceDisposition(
        serviceStatus: Pair<AppStatus, Mode>,
        currentGeneration: Long?,
        vpnRouteEvidence: VpnRouteEvidence,
    ): PassiveVpnRouteEvidenceDisposition {
        val lifecycle = vpnRouteEvidence.lifecycle
        return when {
            serviceStatus.first != AppStatus.Running || serviceStatus.second != Mode.VPN -> {
                PassiveVpnRouteEvidenceDisposition.NOT_VPN_MODE
            }

            lifecycle == null || currentGeneration == null -> {
                PassiveVpnRouteEvidenceDisposition.INCOMPLETE_EVIDENCE
            }

            lifecycle.generation != currentGeneration -> {
                PassiveVpnRouteEvidenceDisposition.STALE_GENERATION
            }

            lifecycle.state !in CapturableVpnRouteLifecycleStates -> {
                PassiveVpnRouteEvidenceDisposition.INELIGIBLE_LIFECYCLE
            }

            vpnRouteEvidence.callbackState != VpnRouteCallbackState.Complete ||
                vpnRouteEvidence.ownerVerification != VpnRouteOwnerVerification.Verified ||
                lifecycle.ownPackageExcluded != true ||
                vpnRouteEvidence.routeConsistency != VpnRouteConsistency.Consistent -> {
                PassiveVpnRouteEvidenceDisposition.INCOMPLETE_EVIDENCE
            }

            vpnRouteEvidence.forwardingOutcome != "unavailable" &&
                vpnRouteEvidence.forwardingLifecycleGeneration != lifecycle.generation -> {
                PassiveVpnRouteEvidenceDisposition.STALE_FORWARDING_GENERATION
            }

            else -> {
                PassiveVpnRouteEvidenceDisposition.CAPTURED
            }
        }
    }
}

private val CapturableVpnRouteLifecycleStates =
    setOf(
        VpnRouteLifecycleState.Established,
        VpnRouteLifecycleState.BridgeReady,
    )

internal fun passiveVpnRouteEvidenceSummary(evidence: PassiveVpnRouteEvidence): String =
    when (evidence.disposition) {
        PassiveVpnRouteEvidenceDisposition.CAPTURED -> {
            "Captured sessionless VPN route evidence: route=${evidence.routeAxis} " +
                "forwarding=${evidence.forwardingAxis} target_reachability=unverified."
        }

        PassiveVpnRouteEvidenceDisposition.NOT_VPN_MODE -> {
            "Skipped because the active runtime is not VPN mode."
        }

        PassiveVpnRouteEvidenceDisposition.STALE_GENERATION -> {
            "Skipped because VPN route evidence did not match the current generation."
        }

        PassiveVpnRouteEvidenceDisposition.INCOMPLETE_EVIDENCE -> {
            "Skipped because current VPN route evidence is incomplete or not owner-verified."
        }

        PassiveVpnRouteEvidenceDisposition.INELIGIBLE_LIFECYCLE -> {
            "Skipped because the VPN route lifecycle is not active."
        }

        PassiveVpnRouteEvidenceDisposition.STALE_FORWARDING_GENERATION -> {
            "Skipped because VPN forwarding evidence belongs to a different generation."
        }
    }
