package com.poyka.ripdpi.service.relay.supervisor

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.RipDpiRelayRuntime
import com.poyka.ripdpi.data.InitialTransportRaceCandidateSnapshot
import com.poyka.ripdpi.data.InitialTransportRaceSnapshot
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.status.InitialTransportSelectionException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.relay.health.RelayHealthDecision
import com.poyka.ripdpi.service.relay.health.RelayHealthDecisionEngine
import com.poyka.ripdpi.service.relay.model.InitialRelayCandidate
import com.poyka.ripdpi.service.relay.model.InitialRelayRaceResult
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.session.config.ConsumedUpstreamConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class InitialRelayRaceRunner(
    private val relayActiveProbe: RelayActiveProbe,
    private val relayHealthDecisionEngine: RelayHealthDecisionEngine,
    private val startCandidate: suspend (InitialRelayCandidate) -> RelayRuntimeSlot,
    private val promoteCandidate: suspend (RelayRuntimeSlot) -> Unit,
    private val stopDiscardedCandidates: suspend (Collection<RelayRuntimeSlot>, RelayRuntimeSlot?) -> Unit,
) {
    suspend fun run(
        plan: InitialRelayRacePlan,
        onState: (InitialTransportRaceSnapshot) -> Unit,
    ): PromotedRelayRuntime =
        coroutineScope {
            validatePlan(plan)
            val slots = ConcurrentHashMap<String, RelayRuntimeSlot>()
            val attempts = Channel<RelayRaceAttempt>(capacity = plan.candidates.size)
            val outcomes = ConcurrentHashMap<String, InitialTransportRaceCandidateSnapshot>()
            plan.candidates.forEach { candidate ->
                outcomes[candidate.profileId] = candidate.toSnapshot(outcome = RaceOutcomePending)
            }
            onState(raceState(state = RaceStateRacing, plan = plan, outcomes = outcomes))

            val jobs =
                plan.candidates.map { candidate ->
                    launch {
                        runCandidate(candidate, plan, slots, outcomes, attempts)
                    }
                }
            var retainedSlot: RelayRuntimeSlot? = null
            var raceFailure: Throwable? = null
            try {
                val raceCompletion = awaitRaceCompletion(attempts, plan.candidates)
                jobs.forEach { it.cancelAndJoin() }

                raceCompletion.winner?.let { winningAttempt ->
                    plan.candidates.forEach { candidate ->
                        outcomes.replacePendingOutcome(candidate, RaceOutcomeCancelled)
                    }
                    val winningSlot = requireNotNull(winningAttempt.slot)
                    stopAndForgetDiscardedCandidates(slots, winningSlot)
                    val promoted = promoteWinner(winningAttempt, winningSlot, plan, outcomes, onState)
                    retainedSlot = winningSlot
                    return@coroutineScope promoted
                }

                if (!raceCompletion.completedBeforeDeadline) {
                    plan.candidates.forEach { candidate ->
                        outcomes.replacePendingOutcome(candidate, RaceOutcomeTimeout)
                    }
                }

                cachedFallback(plan, slots)?.let { (cachedCandidate, cachedSlot) ->
                    stopAndForgetDiscardedCandidates(slots, cachedSlot)
                    val result = InitialRelayRaceResult(cachedCandidate, usedCachedFallback = true, latencyMs = null)
                    promoteLiveCandidate(cachedSlot)
                    onState(
                        raceState(
                            state = RaceStateCachedFallback,
                            plan = plan,
                            outcomes = outcomes,
                            selectedCandidate = cachedCandidate,
                            usedCachedFallback = true,
                        ),
                    )
                    retainedSlot = cachedSlot
                    return@coroutineScope PromotedRelayRuntime(
                        endpoint = requireNotNull(cachedSlot.endpoint),
                        result = result,
                        udpEnabled = cachedSlot.udpEnabled,
                    )
                }

                raceCompletion.provisional?.let { provisionalAttempt ->
                    val provisionalSlot = requireNotNull(provisionalAttempt.slot)
                    stopAndForgetDiscardedCandidates(slots, provisionalSlot)
                    val promoted = promoteProvisional(provisionalAttempt, provisionalSlot, plan, outcomes, onState)
                    retainedSlot = provisionalSlot
                    return@coroutineScope promoted
                }

                onState(raceState(state = RaceStateExhausted, plan = plan, outcomes = outcomes))
                throw InitialTransportSelectionException(
                    "No compatible initial relay transport passed its active probe",
                )
            } catch (
                // Cleanup must preserve cancellation and fatal failures as the primary cause.
                @Suppress("TooGenericExceptionCaught") failure: Throwable,
            ) {
                raceFailure = failure
                throw failure
            } finally {
                cleanupRace(jobs, slots.values, retainedSlot, raceFailure)
            }
        }

    private suspend fun cleanupRace(
        jobs: List<Job>,
        slots: Collection<RelayRuntimeSlot>,
        retainedSlot: RelayRuntimeSlot?,
        originalFailure: Throwable?,
    ) {
        withContext(NonCancellable) {
            jobs.forEach { it.cancelAndJoin() }
            runCatching { stopDiscardedCandidates(slots, retainedSlot) }
                .onFailure { cleanupFailure ->
                    if (originalFailure == null) throw cleanupFailure
                    if (originalFailure !== cleanupFailure) originalFailure.addSuppressed(cleanupFailure)
                }
        }
    }

    private suspend fun stopAndForgetDiscardedCandidates(
        slots: ConcurrentHashMap<String, RelayRuntimeSlot>,
        retainedSlot: RelayRuntimeSlot,
    ) {
        stopDiscardedCandidates(slots.values, retainedSlot)
        slots.entries
            .filter { (_, slot) -> slot !== retainedSlot }
            .map(Map.Entry<String, RelayRuntimeSlot>::key)
            .forEach(slots::remove)
    }

    private suspend fun promoteWinner(
        winningAttempt: RelayRaceAttempt,
        winningSlot: RelayRuntimeSlot,
        plan: InitialRelayRacePlan,
        outcomes: Map<String, InitialTransportRaceCandidateSnapshot>,
        onState: (InitialTransportRaceSnapshot) -> Unit,
    ): PromotedRelayRuntime {
        val result = winningAttempt.toResult()
        promoteLiveCandidate(winningSlot)
        onState(
            raceState(
                state = RaceStateSelected,
                plan = plan,
                outcomes = outcomes,
                selectedCandidate = winningAttempt.candidate,
            ),
        )
        return PromotedRelayRuntime(
            endpoint = requireNotNull(winningSlot.endpoint),
            result = result,
            udpEnabled = winningSlot.udpEnabled,
        )
    }

    private suspend fun promoteProvisional(
        attempt: RelayRaceAttempt,
        slot: RelayRuntimeSlot,
        plan: InitialRelayRacePlan,
        outcomes: Map<String, InitialTransportRaceCandidateSnapshot>,
        onState: (InitialTransportRaceSnapshot) -> Unit,
    ): PromotedRelayRuntime {
        val result = attempt.toResult().copy(verificationInconclusive = true)
        promoteLiveCandidate(slot)
        onState(
            raceState(
                state = RaceStateVerificationInconclusive,
                plan = plan,
                outcomes = outcomes,
                selectedCandidate = attempt.candidate,
            ),
        )
        return PromotedRelayRuntime(
            endpoint = requireNotNull(slot.endpoint),
            result = result,
            udpEnabled = slot.udpEnabled,
        )
    }

    private suspend fun promoteLiveCandidate(slot: RelayRuntimeSlot) {
        if (!slot.job.isActive) {
            throw InitialTransportSelectionException("Initial relay candidate exited before selection")
        }
        promoteCandidate(slot)
    }

    private suspend fun runCandidate(
        candidate: InitialRelayCandidate,
        plan: InitialRelayRacePlan,
        slots: ConcurrentHashMap<String, RelayRuntimeSlot>,
        outcomes: ConcurrentHashMap<String, InitialTransportRaceCandidateSnapshot>,
        attempts: Channel<RelayRaceAttempt>,
    ) {
        try {
            val slot = startCandidate(candidate)
            slots[candidate.profileId] = slot
            val endpoint = requireNotNull(slot.endpoint)
            val result =
                plan.probePlan.targetUrl?.let { targetUrl ->
                    relayActiveProbe.probe(endpoint, targetUrl, plan.probePlan.requirements)
                }
            val decision =
                relayHealthDecisionEngine.evaluateInitialProbe(
                    candidate = candidate,
                    plan = plan,
                    result = result,
                    observedAtMs = System.currentTimeMillis(),
                )
            val outcome = decision.toRaceOutcome()
            outcomes[candidate.profileId] = candidate.toSnapshot(outcome, result?.latencyMs)
            attempts.send(RelayRaceAttempt(candidate, slot, result, decision))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            Logger.w(tag = LogTags.SERVICE) { "Initial relay race candidate kind=${candidate.relayKind} failed" }
            outcomes[candidate.profileId] = candidate.toSnapshot(RaceOutcomeRuntimeFailed)
            attempts.send(RelayRaceAttempt(candidate, slots[candidate.profileId], probeResult = null))
        }
    }

    private suspend fun awaitRaceCompletion(
        attempts: Channel<RelayRaceAttempt>,
        candidates: List<InitialRelayCandidate>,
    ): RaceCompletion {
        var winner: RelayRaceAttempt? = null
        val provisionalByProfile = mutableMapOf<String, RelayRaceAttempt>()
        val completed =
            withTimeoutOrNull(RaceDeadlineMillis) {
                repeat(candidates.size) {
                    val attempt = attempts.receive()
                    if (attempt.decision is RelayHealthDecision.Healthy && attempt.slot?.job?.isActive == true) {
                        winner = attempt
                        return@withTimeoutOrNull true
                    }
                    if (attempt.decision is RelayHealthDecision.Inconclusive && attempt.slot?.job?.isActive == true) {
                        provisionalByProfile[attempt.candidate.profileId] = attempt
                    }
                }
                true
            } ?: false
        val provisional =
            candidates.firstNotNullOfOrNull { candidate ->
                provisionalByProfile[candidate.profileId]?.takeIf { it.slot?.job?.isActive == true }
            }
        return RaceCompletion(winner = winner, provisional = provisional, completedBeforeDeadline = completed)
    }

    private fun cachedFallback(
        plan: InitialRelayRacePlan,
        slots: Map<String, RelayRuntimeSlot>,
    ): Pair<InitialRelayCandidate, RelayRuntimeSlot>? =
        plan.candidates
            .takeIf { it.size > 1 }
            .orEmpty()
            .firstOrNull { it.profileId == plan.cachedFallbackProfileId }
            ?.let { candidate -> slots[candidate.profileId]?.takeIf { it.job.isActive }?.let { candidate to it } }

    private fun validatePlan(plan: InitialRelayRacePlan) {
        require(plan.candidates.size in MinRaceCandidateCount..MaxRaceCandidateCount) {
            "Initial relay preflight requires one or two candidates"
        }
        require(plan.candidates.all { it.profileId.isNotBlank() }) {
            "Initial relay race candidates must use non-blank profile IDs"
        }
        require(
            plan.candidates
                .map(InitialRelayCandidate::profileId)
                .toSet()
                .size == plan.candidates.size,
        ) {
            "Initial relay race candidates must use distinct profile IDs"
        }
        require(
            plan.candidates
                .map(InitialRelayCandidate::transportClass)
                .toSet()
                .size == plan.candidates.size,
        ) {
            "Initial relay race candidates must use distinct transport classes"
        }
        require(!plan.probePlan.requirements.tcpConnect || plan.requirements.tcpConnect) {
            "Initial relay readiness probe cannot require unsupported TCP egress"
        }
        require(!plan.probePlan.requirements.udpAssociate || plan.requirements.udpAssociate) {
            "Initial relay readiness probe cannot require unsupported UDP egress"
        }
    }

    private fun RelayRaceAttempt.toResult(): InitialRelayRaceResult =
        InitialRelayRaceResult(
            selectedCandidate = candidate,
            usedCachedFallback = false,
            latencyMs = probeResult?.latencyMs,
        )

    private fun raceState(
        state: String,
        plan: InitialRelayRacePlan,
        outcomes: Map<String, InitialTransportRaceCandidateSnapshot>,
        selectedCandidate: InitialRelayCandidate? = null,
        usedCachedFallback: Boolean = false,
    ): InitialTransportRaceSnapshot =
        InitialTransportRaceSnapshot(
            state = state,
            candidates =
                plan.candidates.map { candidate ->
                    outcomes[candidate.profileId] ?: candidate.toSnapshot(RaceOutcomePending)
                },
            selectedTransportClass = selectedCandidate?.transportClass?.wireValue,
            usedCachedFallback = usedCachedFallback,
        )

    private fun InitialRelayCandidate.toSnapshot(
        outcome: String,
        latencyMs: Long? = null,
    ): InitialTransportRaceCandidateSnapshot =
        InitialTransportRaceCandidateSnapshot(
            transportClass = transportClass.wireValue,
            outcome = outcome,
            latencyMs = latencyMs?.coerceIn(0L, MaxReportedLatencyMillis),
        )

    private fun MutableMap<String, InitialTransportRaceCandidateSnapshot>.replacePendingOutcome(
        candidate: InitialRelayCandidate,
        outcome: String,
    ) {
        computeIfPresent(candidate.profileId) { _, snapshot ->
            if (snapshot.outcome == RaceOutcomePending) candidate.toSnapshot(outcome) else snapshot
        }
    }

    private data class RelayRaceAttempt(
        val candidate: InitialRelayCandidate,
        val slot: RelayRuntimeSlot?,
        val probeResult: RelayActiveProbeResult?,
        val decision: RelayHealthDecision? = null,
    )

    private fun RelayHealthDecision.toRaceOutcome(): String =
        when (this) {
            is RelayHealthDecision.Healthy -> RaceOutcomeSucceeded
            is RelayHealthDecision.Inconclusive -> RaceOutcomeVerificationInconclusive
            is RelayHealthDecision.ConfirmedFailed -> RaceOutcomeConfirmedFailed
        }

    private data class RaceCompletion(
        val winner: RelayRaceAttempt?,
        val provisional: RelayRaceAttempt?,
        val completedBeforeDeadline: Boolean,
    )

    private companion object {
        const val MinRaceCandidateCount = 1
        const val MaxRaceCandidateCount = 2
        const val RaceDeadlineMillis = 15_000L
        const val MaxReportedLatencyMillis = RaceDeadlineMillis
        const val RaceStateRacing = "racing"
        const val RaceStateSelected = "selected"
        const val RaceStateCachedFallback = "cached_fallback"
        const val RaceStateVerificationInconclusive = "verification_inconclusive"
        const val RaceStateExhausted = "exhausted"
        const val RaceOutcomePending = "pending"
        const val RaceOutcomeSucceeded = "succeeded"
        const val RaceOutcomeVerificationInconclusive = "verification_inconclusive"
        const val RaceOutcomeConfirmedFailed = "confirmed_failed"
        const val RaceOutcomeRuntimeFailed = "runtime_failed"
        const val RaceOutcomeTimeout = "timeout"
        const val RaceOutcomeCancelled = "cancelled"
    }
}

internal class InitialRelayRaceRunnerFactory(
    private val relayActiveProbe: RelayActiveProbe = OkHttpRelayActiveProbe(),
) {
    fun create(
        startCandidate: suspend (InitialRelayCandidate) -> RelayRuntimeSlot,
        promoteCandidate: suspend (RelayRuntimeSlot) -> Unit,
        stopDiscardedCandidates: suspend (Collection<RelayRuntimeSlot>, RelayRuntimeSlot?) -> Unit,
    ): InitialRelayRaceRunner =
        InitialRelayRaceRunner(
            relayActiveProbe = relayActiveProbe,
            relayHealthDecisionEngine = RelayHealthDecisionEngine(),
            startCandidate = startCandidate,
            promoteCandidate = promoteCandidate,
            stopDiscardedCandidates = stopDiscardedCandidates,
        )
}

internal data class RelayRuntimeSlot(
    val runtime: RipDpiRelayRuntime,
    val job: Job,
    val exitCause: CompletableDeferred<SupervisorExitCause>,
    val stopRequested: AtomicBoolean,
    val shouldReportExit: AtomicBoolean,
    val exitReported: AtomicBoolean,
    val onUnexpectedExit: suspend (SupervisorExitCause) -> Unit,
    val udpEnabled: Boolean,
    val localNetworkDependent: Boolean,
    val consumedConfiguration: ConsumedUpstreamConfiguration,
    @Volatile var endpoint: LocalProxyEndpoint? = null,
    /** Session credentials the native relay listener requires; `null` for helper and subprocess relays. */
    val listenerCredentials: com.poyka.ripdpi.core.LocalSocksCredentials? = null,
)
