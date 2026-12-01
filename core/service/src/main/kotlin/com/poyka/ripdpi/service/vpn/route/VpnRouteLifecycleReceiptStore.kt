package com.poyka.ripdpi.service.vpn.route

import android.os.Build
import com.poyka.ripdpi.data.network.VpnRouteAppRoutingShape
import com.poyka.ripdpi.data.network.VpnRouteCallbackState
import com.poyka.ripdpi.data.network.VpnRouteConsistency
import com.poyka.ripdpi.data.network.VpnRouteEvidence
import com.poyka.ripdpi.data.network.VpnRouteEvidenceProvider
import com.poyka.ripdpi.data.network.VpnRouteFamilyIpv4
import com.poyka.ripdpi.data.network.VpnRouteFamilyIpv6
import com.poyka.ripdpi.data.network.VpnRouteLifecycleReceipt
import com.poyka.ripdpi.data.network.VpnRouteLifecycleState
import com.poyka.ripdpi.data.network.VpnRouteObservationConvergenceMillis
import com.poyka.ripdpi.data.network.VpnRouteOwnerVerification
import com.poyka.ripdpi.data.network.boundedNetworkPathCount
import com.poyka.ripdpi.data.network.networkPathMtuBand
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.vpn.tunnel.PrivateTunIdentity
import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.effectiveDnsServers
import com.poyka.ripdpi.service.vpn.tunnel.routePlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VpnRouteLifecycleReceiptStore
    internal constructor(
        private val nanoTime: () -> Long,
    ) : VpnRouteEvidenceProvider {
        @Inject
        constructor() : this(System::nanoTime)

        private val nextGeneration = AtomicLong()
        private val changeCounter = MutableStateFlow(0L)
        private val publishedEvidence = AtomicReference(VpnRouteEvidence())

        @Volatile
        private var publishedAtNanos = 0L
        private val pendingReceipts = linkedMapOf<Long, ReceiptRecord>()
        private val callbackReducer = VpnRouteCallbackReducer()
        private var activeReceipt: ReceiptRecord? = null

        override val changes: StateFlow<Long> = changeCounter.asStateFlow()

        @Synchronized
        fun beginIntended(
            ipv6Enabled: Boolean,
            dns: String,
            appRoutingPlan: VpnAppRoutingPlan,
            ownPackage: String?,
            networkParameters: VpnTunnelNetworkParameters,
            apiLevel: Int,
            profileInterface: VpnProfileInterface? = null,
        ): Long {
            val generation = nextGeneration.incrementAndGet()
            // Same sources as the Builder (createBuilder), so the receipt names only what is installed.
            val profilePlan = profileInterface?.routePlan(dns)
            val addressFamilies =
                profilePlan?.addresses?.map { it.address }?.let(::familiesOf)
                    ?: intendedDefaultRouteFamilies(ipv6Enabled)
            val routeFamilies =
                profilePlan
                    ?.routes
                    ?.filter { it.prefixLength == 0 }
                    ?.map { it.address }
                    ?.let(::familiesOf) ?: addressFamilies
            pendingReceipts[generation] =
                ReceiptRecord(
                    receipt =
                        VpnRouteLifecycleReceipt(
                            generation = generation,
                            state = VpnRouteLifecycleState.Intended,
                            intendedDefaultRouteFamilies = routeFamilies,
                            addressFamilies = addressFamilies,
                            dnsServerFamilies =
                                (profileInterface?.effectiveDnsServers(dns) ?: listOf(dns))
                                    .flatMap(::dnsAddressFamilies)
                                    .distinct()
                                    .sorted(),
                            appRoutingShape = appRoutingPlan.shape(),
                            configuredAppCount = boundedNetworkPathCount(appRoutingPlan.configuredAppCount()),
                            ownPackageExcluded = appRoutingPlan.excludesOwnPackage(ownPackage),
                            ipv6Intent = ipv6Enabled,
                            mtuBand = networkPathMtuBand(networkParameters.tunnelMtu),
                            metered = networkParameters.metered.takeIf { apiLevel >= Build.VERSION_CODES.Q },
                        ),
                    callbackAnchor =
                        callbackReducer.generationAnchor(
                            replacingTunIdentity =
                                activeReceipt
                                    ?.takeIf { it.receipt.state in replaceableLifecycleStates }
                                    ?.tunIdentity,
                        ),
                )
            publishCurrent()
            return generation
        }

        @Synchronized
        internal fun markEstablished(
            generation: Long,
            tunIdentity: PrivateTunIdentity?,
        ) {
            val intended =
                pendingReceipts.remove(generation)?.takeIf {
                    activeReceipt
                        ?.receipt
                        ?.generation
                        ?.let { activeGeneration -> generation > activeGeneration } != false
                } ?: return
            activeReceipt =
                intended
                    .withState(VpnRouteLifecycleState.Established)
                    .copy(convergenceStartedAtNanos = nanoTime(), tunIdentity = tunIdentity)
            publishCurrent()
        }

        @Synchronized
        fun abortIntended(generation: Long) {
            if (pendingReceipts.remove(generation) != null) publishCurrent()
        }

        @Synchronized
        fun markBridgeReady(
            generation: Long,
            appliedTunnelReceiptGeneration: Long? = null,
        ) {
            val current = activeReceipt?.takeIf { it.receipt.generation == generation } ?: return
            activeReceipt =
                current.copy(
                    receipt =
                        current.receipt.copy(
                            state = VpnRouteLifecycleState.BridgeReady,
                            appliedTunnelReceiptGeneration = appliedTunnelReceiptGeneration,
                        ),
                )
            publishCurrent(refreshRouteEvidenceAge = false)
        }

        @Synchronized
        fun markEnded(
            generation: Long,
            state: VpnRouteLifecycleState,
        ) {
            require(state == VpnRouteLifecycleState.FailClosed || state == VpnRouteLifecycleState.Closed)
            updateActive(
                generation = generation,
                state = state,
                forwardingOutcome = "fail_closed".takeIf { state == VpnRouteLifecycleState.FailClosed },
                forwardingTerminal = true.takeIf { state == VpnRouteLifecycleState.FailClosed },
            )
        }

        @Synchronized
        fun recordForwardingOutcome(
            generation: Long,
            outcome: String,
            terminal: Boolean,
            revision: Long,
        ) {
            val current =
                activeReceipt?.takeIf {
                    it.receipt.generation == generation &&
                        it.receipt.state in liveLifecycleStates &&
                        it.receipt.state != VpnRouteLifecycleState.FailClosed
                } ?: return
            val safeOutcome = outcome.takeIf(AllowedForwardingOutcomes::contains) ?: "unavailable"
            val staleRevision = revision <= current.forwardingRevision
            val unchanged = current.forwardingOutcome == safeOutcome && current.forwardingTerminal == terminal
            if (!staleRevision && unchanged) {
                activeReceipt = current.copy(forwardingRevision = revision)
            } else if (!staleRevision) {
                activeReceipt =
                    current.copy(
                        forwardingOutcome = safeOutcome,
                        forwardingTerminal = terminal,
                        forwardingRevision = revision,
                    )
                publishCurrent(refreshRouteEvidenceAge = false)
            }
        }

        @get:Synchronized
        val lifecycleReceipt: VpnRouteLifecycleReceipt?
            get() = currentRecord()?.receipt

        @Synchronized
        fun hasCorrelatableReceipt(): Boolean =
            pendingReceipts.isNotEmpty() || activeReceipt?.receipt?.state in liveLifecycleStates

        @Synchronized
        fun setObserverAvailable(available: Boolean) {
            callbackReducer.setObserverAvailable(available)
            publishCurrent()
        }

        @Synchronized
        fun observeAvailable(networkKey: Any) {
            callbackReducer.observeAvailable(networkKey)
            publishCurrent()
        }

        @Synchronized
        fun observeCapabilities(
            networkKey: Any,
            hasInternet: Boolean,
            validated: Boolean,
            captivePortal: Boolean,
            ownerVerification: VpnRouteOwnerVerification,
        ) {
            callbackReducer.observeCapabilities(
                networkKey = networkKey,
                hasInternet = hasInternet,
                validated = validated,
                captivePortal = captivePortal,
                ownerVerification = ownerVerification,
            )
            publishCurrent()
        }

        @Synchronized
        internal fun observeDefaultRoutes(
            networkKey: Any,
            families: Set<String>,
            tunIdentity: PrivateTunIdentity?,
        ) {
            callbackReducer.observeDefaultRoutes(networkKey, families, tunIdentity)
            publishCurrent()
        }

        @Synchronized
        fun observeLost(networkKey: Any) {
            callbackReducer.observeLost(networkKey)
            publishCurrent()
        }

        @Synchronized
        fun discardObservation(networkKey: Any) {
            callbackReducer.discard(networkKey)
            publishCurrent()
        }

        @Synchronized
        override fun capture(): VpnRouteEvidence {
            val evidence = publishedEvidence.get()
            if (evidence.lifecycle == null || publishedAtNanos == 0L) return evidence
            val ageNanos = (nanoTime() - publishedAtNanos).coerceAtLeast(0L)
            val agedEvidence = evidence.copy(evidenceAgeBand = evidenceAgeBand(ageNanos))
            val convergenceAgeNanos =
                currentRecord()
                    ?.convergenceStartedAtNanos
                    ?.let { startedAt -> (nanoTime() - startedAt).coerceAtLeast(0L) }
            return if (
                agedEvidence.callbackState == VpnRouteCallbackState.Awaiting &&
                convergenceAgeNanos != null &&
                convergenceAgeNanos >= VpnRouteObservationConvergenceMillis * NanosPerMillisecond
            ) {
                agedEvidence.copy(callbackState = VpnRouteCallbackState.TimedOut)
            } else {
                agedEvidence
            }
        }

        @Synchronized
        override fun convergenceRefreshDelayMillis(): Long? {
            val startedAt = currentRecord()?.convergenceStartedAtNanos
            return if (
                publishedEvidence.get().callbackState == VpnRouteCallbackState.Awaiting &&
                startedAt != null
            ) {
                val elapsedNanos = (nanoTime() - startedAt).coerceAtLeast(0L)
                val remainingNanos =
                    (VpnRouteObservationConvergenceMillis * NanosPerMillisecond - elapsedNanos).coerceAtLeast(0L)
                (remainingNanos + NanosPerMillisecond - 1L) / NanosPerMillisecond
            } else {
                null
            }
        }

        private fun updateActive(
            generation: Long,
            state: VpnRouteLifecycleState,
            forwardingOutcome: String? = null,
            forwardingTerminal: Boolean? = null,
        ) {
            val current = activeReceipt?.takeIf { it.receipt.generation == generation } ?: return
            callbackReducer.clearTunIdentities()
            activeReceipt =
                current.withState(state).let { updated ->
                    if (forwardingOutcome == null) {
                        updated
                    } else {
                        updated.copy(
                            forwardingOutcome = forwardingOutcome,
                            forwardingTerminal = forwardingTerminal,
                        )
                    }
                }
            publishCurrent()
        }

        private fun publishCurrent(refreshRouteEvidenceAge: Boolean = true) {
            val record = currentRecord()
            publishedEvidence.set(
                record?.let { callbackReducer.project(it) } ?: VpnRouteEvidence(),
            )
            if (refreshRouteEvidenceAge) publishedAtNanos = nanoTime()
            changeCounter.value += 1L
        }

        private fun currentRecord(): ReceiptRecord? =
            activeReceipt
                ?.takeIf { it.receipt.state in liveLifecycleStates }
                ?: pendingReceipts.values.lastOrNull()
                ?: activeReceipt
    }

internal fun VpnRouteEvidence.isEligibleForInPathLease(): Boolean =
    lifecycle?.state == VpnRouteLifecycleState.BridgeReady &&
        callbackState == VpnRouteCallbackState.Complete &&
        callbackRevision != null &&
        ownerVerification == VpnRouteOwnerVerification.Verified &&
        routeConsistency == VpnRouteConsistency.Consistent &&
        forwardingTerminal != true

private val replaceableLifecycleStates =
    setOf(VpnRouteLifecycleState.Established, VpnRouteLifecycleState.BridgeReady)

private val liveLifecycleStates =
    setOf(
        VpnRouteLifecycleState.Established,
        VpnRouteLifecycleState.BridgeReady,
        VpnRouteLifecycleState.FailClosed,
    )

private data class ReceiptRecord(
    val receipt: VpnRouteLifecycleReceipt,
    val callbackAnchor: CallbackGenerationAnchor,
    val forwardingOutcome: String = "unavailable",
    val forwardingTerminal: Boolean? = null,
    val forwardingRevision: Long = 0L,
    val convergenceStartedAtNanos: Long? = null,
    val tunIdentity: PrivateTunIdentity? = null,
) {
    fun withState(state: VpnRouteLifecycleState): ReceiptRecord {
        val updatedReceipt = receipt.copy(state = state)
        return copy(
            receipt = updatedReceipt,
            tunIdentity =
                tunIdentity.takeUnless {
                    state == VpnRouteLifecycleState.Closed || state == VpnRouteLifecycleState.FailClosed
                },
        )
    }
}

private class VpnRouteCallbackReducer {
    private val candidates = linkedMapOf<Any, CallbackCandidate>()
    private var eventOrder = 0L
    private var revision = 0L
    private var lastFingerprint: CallbackFingerprint? = null
    private val losses = mutableMapOf<Any, CallbackLoss>()
    private var observerAvailable = true

    fun generationAnchor(replacingTunIdentity: PrivateTunIdentity?): CallbackGenerationAnchor =
        CallbackGenerationAnchor(
            eventFloor = eventOrder,
            preexistingNetworkKeys = candidates.keys.toSet(),
            verifiedPreexistingNetworkKeys =
                if (replacingTunIdentity != null) {
                    candidates
                        .filterValues { candidate ->
                            candidate.capabilities?.ownerVerification == VpnRouteOwnerVerification.Verified &&
                                candidate.routes?.tunIdentity?.matches(replacingTunIdentity) == true
                        }.keys
                        .toSet()
                } else {
                    emptySet()
                },
        )

    fun setObserverAvailable(available: Boolean) {
        observerAvailable = available
        if (!available) {
            candidates.clear()
            losses.clear()
            lastFingerprint = null
        }
    }

    fun clearTunIdentities() {
        candidates.values.forEach { candidate -> candidate.routes = candidate.routes?.copy(tunIdentity = null) }
        losses.clear()
    }

    fun observeAvailable(networkKey: Any) {
        observerAvailable = true
        eventOrder += 1L
        losses.remove(networkKey)
        candidates.getOrPut(networkKey, ::CallbackCandidate).availableOrder = eventOrder
    }

    fun observeCapabilities(
        networkKey: Any,
        hasInternet: Boolean,
        validated: Boolean,
        captivePortal: Boolean,
        ownerVerification: VpnRouteOwnerVerification,
    ) {
        observerAvailable = true
        eventOrder += 1L
        losses.remove(networkKey)
        candidates.getOrPut(networkKey, ::CallbackCandidate).capabilities =
            CallbackCapabilities(
                eventOrder = eventOrder,
                hasInternet = hasInternet,
                validated = validated,
                captivePortal = captivePortal,
                ownerVerification = ownerVerification,
            )
    }

    fun observeDefaultRoutes(
        networkKey: Any,
        families: Set<String>,
        tunIdentity: PrivateTunIdentity?,
    ) {
        observerAvailable = true
        eventOrder += 1L
        losses.remove(networkKey)
        candidates.getOrPut(networkKey, ::CallbackCandidate).routes =
            CallbackRoutes(
                eventOrder = eventOrder,
                families = families.filter(::isSupportedRouteFamily).sorted(),
                tunIdentity = tunIdentity,
            )
    }

    fun observeLost(networkKey: Any) {
        eventOrder += 1L
        val lost = candidates.remove(networkKey)
        losses[networkKey] = CallbackLoss(eventOrder, lost?.routes?.tunIdentity)
        if (lastFingerprint?.networkKey == networkKey) lastFingerprint = null
    }

    fun discard(networkKey: Any) {
        candidates.remove(networkKey)
    }

    fun project(record: ReceiptRecord): VpnRouteEvidence =
        when {
            record.receipt.state !in liveLifecycleStates -> VpnRouteEvidence(lifecycle = record.receipt)
            !observerAvailable -> VpnRouteEvidence(lifecycle = record.receipt)
            else -> projectLiveEvidence(record)
        }.copy(
            forwardingOutcome = record.forwardingOutcome,
            forwardingLifecycleGeneration =
                record.receipt.generation.takeIf { record.forwardingOutcome != "unavailable" },
            forwardingTerminal = record.forwardingTerminal,
        ).also { evidence ->
            if (!evidence.isEligibleForInPathLease()) {
                lastFingerprint = null
            }
        }

    private fun projectLiveEvidence(record: ReceiptRecord): VpnRouteEvidence {
        val receipt = record.receipt
        val anchor = record.callbackAnchor
        val complete = selectCompleteCandidate(record)
        return if (complete == null) {
            lastFingerprint = null
            val state =
                if (hasCurrentGenerationLoss(record) && !hasPartialCandidate(anchor)) {
                    VpnRouteCallbackState.Lost
                } else {
                    VpnRouteCallbackState.Awaiting
                }
            VpnRouteEvidence(
                lifecycle = receipt,
                callbackState = state,
                vpnPresent = false.takeIf { state == VpnRouteCallbackState.Lost },
            )
        } else {
            projectCompleteEvidence(receipt, complete)
        }
    }

    private fun hasCurrentGenerationLoss(record: ReceiptRecord): Boolean =
        losses.any { (networkKey, loss) ->
            val currentLoss = loss.eventOrder > record.callbackAnchor.eventFloor
            val anchored = networkKey in record.callbackAnchor.preexistingNetworkKeys
            val boundToCurrentTun = loss.tunIdentity?.let { record.tunIdentity?.matches(it) } == true
            currentLoss && (!anchored || boundToCurrentTun)
        }

    private fun hasPartialCandidate(anchor: CallbackGenerationAnchor): Boolean =
        candidates.any { (_, candidate) ->
            candidate.hasEventAfter(anchor.eventFloor)
        }

    private fun projectCompleteEvidence(
        receipt: VpnRouteLifecycleReceipt,
        complete: CompleteCallbackCandidate,
    ): VpnRouteEvidence {
        val fingerprint = complete.fingerprint(receipt.generation)
        if (fingerprint != lastFingerprint) {
            revision += 1L
            lastFingerprint = fingerprint
        }
        return VpnRouteEvidence(
            lifecycle = receipt,
            callbackState = VpnRouteCallbackState.Complete,
            callbackRevision = revision,
            ownerVerification = complete.capabilities.ownerVerification,
            observedDefaultRouteFamilies = complete.routes.families,
            routeConsistency =
                if (complete.routes.families == receipt.intendedDefaultRouteFamilies) {
                    VpnRouteConsistency.Consistent
                } else {
                    VpnRouteConsistency.Mismatch
                },
            vpnPresent = true,
            hasInternet = complete.capabilities.hasInternet,
            validated = complete.capabilities.validated,
            captivePortal = complete.capabilities.captivePortal,
        )
    }

    private fun selectCompleteCandidate(record: ReceiptRecord): CompleteCallbackCandidate? =
        candidates
            .asSequence()
            .mapNotNull { (key, candidate) -> candidate.complete(key, record.callbackAnchor, record.tunIdentity) }
            .maxByOrNull(CompleteCallbackCandidate::eventOrder)
}

private data class CallbackLoss(
    val eventOrder: Long,
    val tunIdentity: PrivateTunIdentity?,
)

private data class CallbackGenerationAnchor(
    val eventFloor: Long,
    val preexistingNetworkKeys: Set<Any>,
    val verifiedPreexistingNetworkKeys: Set<Any>,
)

private class CallbackCandidate {
    var availableOrder: Long? = null

    // Android updates these axes independently; loss/discard clears the candidate.
    var capabilities: CallbackCapabilities? = null
    var routes: CallbackRoutes? = null

    fun complete(
        networkKey: Any,
        anchor: CallbackGenerationAnchor,
        tunIdentity: PrivateTunIdentity?,
    ): CompleteCallbackCandidate? {
        val retainedVerifiedOwner = networkKey in anchor.verifiedPreexistingNetworkKeys
        val completeCapabilities =
            capabilities?.takeIf {
                if (networkKey in anchor.preexistingNetworkKeys) {
                    retainedVerifiedOwner && it.ownerVerification == VpnRouteOwnerVerification.Verified
                } else {
                    it.eventOrder > anchor.eventFloor
                }
            }
        val completeRoutes =
            routes?.takeIf {
                it.eventOrder > anchor.eventFloor &&
                    tunIdentity != null && it.tunIdentity?.matches(tunIdentity) == true
            }
        return if (completeCapabilities != null && completeRoutes != null) {
            CompleteCallbackCandidate(networkKey, completeCapabilities, completeRoutes)
        } else {
            null
        }
    }

    fun hasEventAfter(callbackFloor: Long): Boolean =
        availableOrder?.let { it > callbackFloor } == true ||
            capabilities?.eventOrder?.let { it > callbackFloor } == true ||
            routes?.eventOrder?.let { it > callbackFloor } == true
}

private data class CallbackCapabilities(
    val eventOrder: Long,
    val hasInternet: Boolean,
    val validated: Boolean,
    val captivePortal: Boolean,
    val ownerVerification: VpnRouteOwnerVerification,
)

private data class CallbackRoutes(
    val eventOrder: Long,
    val families: List<String>,
    val tunIdentity: PrivateTunIdentity?,
)

private data class CompleteCallbackCandidate(
    val networkKey: Any,
    val capabilities: CallbackCapabilities,
    val routes: CallbackRoutes,
) {
    fun eventOrder(): Long = maxOf(capabilities.eventOrder, routes.eventOrder)

    fun fingerprint(generation: Long): CallbackFingerprint =
        CallbackFingerprint(
            generation = generation,
            networkKey = networkKey,
            hasInternet = capabilities.hasInternet,
            validated = capabilities.validated,
            captivePortal = capabilities.captivePortal,
            ownerVerification = capabilities.ownerVerification,
            routeFamilies = routes.families,
        )
}

private data class CallbackFingerprint(
    val generation: Long,
    val networkKey: Any,
    val hasInternet: Boolean,
    val validated: Boolean,
    val captivePortal: Boolean,
    val ownerVerification: VpnRouteOwnerVerification,
    val routeFamilies: List<String>,
)

private fun isSupportedRouteFamily(family: String): Boolean =
    family == VpnRouteFamilyIpv4 || family == VpnRouteFamilyIpv6

private fun intendedDefaultRouteFamilies(ipv6Enabled: Boolean): List<String> =
    if (ipv6Enabled) listOf(VpnRouteFamilyIpv4, VpnRouteFamilyIpv6) else listOf(VpnRouteFamilyIpv4)

private fun familiesOf(addresses: List<String>): List<String> =
    addresses.map { if (':' in it) VpnRouteFamilyIpv6 else VpnRouteFamilyIpv4 }.distinct().sorted()

private fun dnsAddressFamilies(dns: String): List<String> =
    when {
        dns.isBlank() -> emptyList()
        ':' in dns -> listOf(VpnRouteFamilyIpv6)
        dns.count { it == '.' } == Ipv4SeparatorCount -> listOf(VpnRouteFamilyIpv4)
        else -> emptyList()
    }

private const val Ipv4SeparatorCount = 3
private const val NanosPerMillisecond = 1_000_000L
private const val FreshEvidenceNanos = 5_000_000_000L
private const val RecentEvidenceNanos = 60_000_000_000L

private val AllowedForwardingOutcomes =
    setOf(
        "unavailable",
        "fail_closed",
        "evidence_unavailable",
        "evidence_unavailable_partial",
        "no_flow",
        "tun_ingress_no_upstream",
        "upstream_open_no_payload",
        "outbound_only",
        "tun_return_without_proxy_outbound",
        "proxy_outbound_observed",
        "cross_layer_return_observed",
    )

private fun evidenceAgeBand(ageNanos: Long): String =
    when {
        ageNanos <= FreshEvidenceNanos -> "fresh"
        ageNanos <= RecentEvidenceNanos -> "recent"
        else -> "stale"
    }

private fun VpnAppRoutingPlan.shape(): VpnRouteAppRoutingShape =
    when (this) {
        is VpnAppRoutingPlan.AllowOnly -> VpnRouteAppRoutingShape.AllowOnly
        is VpnAppRoutingPlan.Disallow -> VpnRouteAppRoutingShape.Disallow
    }

private fun VpnAppRoutingPlan.configuredAppCount(): Int =
    when (this) {
        is VpnAppRoutingPlan.AllowOnly -> packages.size
        is VpnAppRoutingPlan.Disallow -> packages.size
    }

private fun VpnAppRoutingPlan.excludesOwnPackage(ownPackage: String?): Boolean =
    ownPackage
        ?.takeIf(String::isNotBlank)
        ?.let { packageName ->
            when (this) {
                is VpnAppRoutingPlan.AllowOnly -> packageName !in packages
                is VpnAppRoutingPlan.Disallow -> packageName in packages
            }
        } ?: false
