package com.poyka.ripdpi.service.runtime.receipt

import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyFailure
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCommandStartAuthority
import com.poyka.ripdpi.service.lifecycle.controller.ExplicitUserStartGuard
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.policy.applied.RuntimeTunnelReadyEvidence
import com.poyka.ripdpi.service.policy.applied.dnsMaterial
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeSession
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.runtimeDnsSummary
import javax.inject.Inject
import javax.inject.Singleton

/** Owns configuration receipts; publishing a policy or observing Connected never acknowledges it. */
@Singleton
internal class RuntimeConfigurationLifecycle
    @Inject
    constructor(
        private val store: AppliedRuntimeConfigurationStore,
        private val identities: RuntimeConfigurationIdentityFactory,
    ) {
        private val receipts = RuntimeReadyReceiptFactory(identities)

        suspend fun begin(
            session: ServiceRuntimeSession,
            resolution: ConnectionPolicyResolution,
            reason: String,
        ) {
            val requested = resolution.requestedConfiguration
            val current = kotlinx.coroutines.currentCoroutineContext()[RuntimeCommandStartAuthority]?.original
            val original =
                if (current != null && current.receipt.commandId != session.lastPositiveReceipt?.commandId) {
                    current
                } else {
                    session.nextAppliedIntent()
                }
            val attempt =
                RuntimeConfigurationAttempt(
                    runtimeId = session.runtimeId,
                    revision = session.nextConfigurationRevision(),
                    mode = session.mode,
                    requestedSelection = requested.selection,
                    reason = reason.applyReason(),
                    originalIntent = original,
                    catalogGeneration = resolution.catalogGeneration,
                )
            check(store.begin(attempt, requested.identity)) { "Configuration attempt was rejected" }
            session.configurationAttempt = attempt
        }

        fun ready(
            session: ServiceRuntimeSession,
            resolution: ConnectionPolicyResolution,
            evidence: RuntimeStartEvidence,
            observedAt: Long,
            authority: ExplicitUserStartGuard?,
        ) {
            val requested = resolution.requestedConfiguration
            val attempt = checkNotNull(session.configurationAttempt) { "Configuration attempt was not captured" }
            val receipt = receipts.build(session, resolution, evidence, observedAt, attempt)
            val configuration = receipt.configuration
            val provisioned = receipt.provisionedRequestedIdentity
            val acknowledge = {
                if (provisioned == null) {
                    store.acknowledge(attempt, configuration, receipt.measurementProof)
                } else {
                    store.acknowledgeProvisioned(
                        attempt,
                        configuration,
                        requested.identity,
                        provisioned,
                        receipt.measurementProof,
                    )
                }
            }
            if (authority == null) {
                check(acknowledge()) { "Runtime configuration acknowledgment rejected" }
            } else if (!authority.runIfCurrent {
                    check(acknowledge()) { "Runtime configuration acknowledgment rejected" }
                }
            ) {
                throw kotlinx.coroutines.CancellationException("Start intent superseded before acknowledgment")
            }
            session.lastPositiveReceipt = attempt.originalIntent.receipt
            session.lastPositiveAppliedIdentity =
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedUseIdentity(
                    attempt.runtimeId,
                    attempt.revision,
                    attempt.mode.preferenceValue,
                )
        }

        fun publishIfCurrent(
            session: ServiceRuntimeSession,
            publish: () -> Unit,
        ): Boolean = session.configurationAttempt?.let { store.publishIfCurrent(it, publish) } == true

        fun beginDns(
            session: VpnRuntimeSession,
            resolution: ConnectionPolicyResolution,
        ) {
            val previous = store.lastConfirmed(session.mode) ?: return
            val automatic = resolution.resolverFallbackReason != null
            val attempt =
                RuntimeConfigurationAttempt(
                    session.runtimeId,
                    session.nextConfigurationRevision(),
                    session.mode,
                    previous.requestedSelection,
                    if (automatic) {
                        RuntimeConfigurationApplyReason.DnsFailover
                    } else {
                        RuntimeConfigurationApplyReason.DnsRefresh
                    },
                    session.nextAppliedIntent(),
                    resolution.catalogGeneration,
                )
            if (store.beginDns(attempt, if (automatic) null else resolution.requestedConfiguration.identity)) {
                session.configurationAttempt = attempt
            }
        }

        fun dnsReady(
            session: VpnRuntimeSession,
            observedAt: Long,
            tunnel: RuntimeTunnelReadyEvidence,
        ) {
            val previous = store.lastConfirmed(session.mode) ?: return
            val attempt = session.configurationAttempt ?: return
            val dnsIdentity = identities.capture(emptyList(), tunnel.dnsMaterial())
            check(
                store.acknowledge(
                    attempt,
                    previous.copy(
                        revision = attempt.revision,
                        appliedAt = observedAt,
                        dns = tunnel.resolverDns.runtimeDnsSummary(),
                        reason = attempt.reason,
                    ),
                    null,
                ),
            ) { "DNS configuration acknowledgment rejected" }
            session.lastPositiveReceipt = attempt.originalIntent.receipt
            session.lastPositiveAppliedIdentity =
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedUseIdentity(
                    attempt.runtimeId,
                    attempt.revision,
                    attempt.mode.preferenceValue,
                )
            session.effectiveConfigurationIdentity = session.effectiveConfigurationIdentity?.withDns(dnsIdentity)
            session.effectiveProviderIdentity = session.effectiveProviderIdentity?.withDns(dnsIdentity)
        }

        fun failed(
            session: ServiceRuntimeSession?,
            failure: RuntimeConfigurationApplyFailure,
            retainHandoverClaim: Boolean = false,
        ) {
            session?.configurationAttempt?.let { store.fail(it, failure, retainHandoverClaim) }
        }

        fun serviceStatusChanged(
            session: ServiceRuntimeSession?,
            status: com.poyka.ripdpi.data.status.ServiceStatus,
            retainHandoverClaim: Boolean = false,
        ) {
            when (status) {
                com.poyka.ripdpi.data.status.ServiceStatus.Failed -> {
                    failed(
                        session,
                        RuntimeConfigurationApplyFailure.RuntimeRejected,
                        retainHandoverClaim,
                    )
                }

                com.poyka.ripdpi.data.status.ServiceStatus.Disconnected -> {
                    stopped(session)
                }

                else -> {}
            }
        }

        fun stopped(session: ServiceRuntimeSession?) {
            session?.let { store.stopped(it.mode, it.runtimeId) }
        }
    }

private fun String.applyReason(): RuntimeConfigurationApplyReason =
    when (this) {
        "network_handover" -> RuntimeConfigurationApplyReason.NetworkHandover
        "selector_reload" -> RuntimeConfigurationApplyReason.SelectorReload
        "transport_failover" -> RuntimeConfigurationApplyReason.TransportFailover
        "routing_policy_refresh", "destination_policy_changed" -> RuntimeConfigurationApplyReason.PolicyRefresh
        else -> RuntimeConfigurationApplyReason.InitialStart
    }
