package com.poyka.ripdpi.subscription.selector

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.status.Mode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import javax.inject.Singleton

/**
 * Runs a [SelectorUrltestProber] loop for every selector group that carries a
 * urltest [com.poyka.ripdpi.data.SelectorFailover], for as long as the coordinator
 * is [start]ed. Tracks the group set reactively (via
 * [ProxyGroupRepository.groups]) so a newly-imported or refreshed urltest group
 * starts probing without a service restart, and a removed one stops.
 *
 * The prober updates the persisted selection on a latency win, which the wired
 * [com.poyka.ripdpi.service.relay.selector.SelectorReloadCoordinator] turns into a live
 * exit hot-reload — closing the loop from "urltest policy parsed" to "live exit
 * switched on latency".
 */
@Singleton
class SelectorUrltestCoordinator(
    private val scope: CoroutineScope,
    private val groupRepository: ProxyGroupRepository,
    private val prober: SelectorUrltestProber,
    private val scopeChanges: Flow<Unit> = emptyFlow(),
    private val recoveryRequests: Flow<Unit> = emptyFlow(),
) {
    private val lock = Any()
    private var generation = 0L
    private var watchJob: Job? = null
    private var subscriptionReady = CompletableDeferred<Unit>()
    private var subscriptionFailure: Exception? = null
    private val owners = mutableSetOf<Mode>()
    private val proberJobs = mutableMapOf<String, RunningProbe>()

    /** Startup retries subscribe again only after the earlier observer has stopped. */
    suspend fun awaitSubscription() {
        val failed = synchronized(lock) { watchJob?.takeIf { subscriptionFailure != null } }
        failed?.join()
        val ready =
            synchronized(lock) {
                if (owners.isNotEmpty() && watchJob?.isActive != true) watch()
                subscriptionReady
            }
        ready.await()
        synchronized(lock) {
            if (subscriptionReady === ready) subscriptionFailure?.let { throw it }
        }
    }

    /** Begins watching for urltest groups while any service owner is alive. */
    fun start(owner: Mode) =
        synchronized(lock) {
            owners.add(owner)
            if (watchJob?.isActive != true) watch()
        }

    @Suppress("TooGenericExceptionCaught")
    private fun watch() {
        val observedGeneration = ++generation
        val ready = CompletableDeferred<Unit>()
        subscriptionReady = ready
        subscriptionFailure = null
        watchJob =
            scope.launch {
                try {
                    coroutineScope {
                        val watcherScope = this
                        val recovery = recoveryRequests.shareIn(watcherScope, SharingStarted.Eagerly)
                        launch {
                            scopeChanges.collect {
                                groupRepository.list().forEach { prober.invalidateChangedQualityScope(it) }
                            }
                        }
                        groupRepository.groups().map(::urltestGroups).distinctUntilChanged().collect {
                            reconcile(it, observedGeneration, watcherScope, recovery)
                            ready.complete(Unit)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    synchronized(lock) { if (subscriptionReady === ready) subscriptionFailure = failure }
                    ready.completeExceptionally(failure)
                    co.touchlab.kermit.Logger
                        .w { "Selector probes unavailable: ${failure.javaClass.simpleName}" }
                } finally {
                    ready.cancel()
                }
            }
        watchJob?.invokeOnCompletion { ready.cancel() }
    }

    /** Last-owner stop fences reconciliation and cancels the watcher and its child probes. */
    fun stop(owner: Mode) =
        synchronized(lock) {
            if (!owners.remove(owner) || owners.isNotEmpty()) return@synchronized
            generation++
            watchJob?.cancel()
            watchJob = null
            proberJobs.forEach { (id, running) ->
                running.job.cancel()
                prober.invalidatePendingSelection(id)
            }
            proberJobs.clear()
        }

    private fun urltestGroups(groups: List<ProxyGroup>): List<ProxyGroup> =
        groups.filter { it.failover != null && it.members.size >= MinMembers }

    private fun reconcile(
        groups: List<ProxyGroup>,
        observedGeneration: Long,
        watcherScope: CoroutineScope,
        recoveryRequests: Flow<Unit>,
    ) = synchronized(lock) {
        if (owners.isEmpty() || generation != observedGeneration) return@synchronized
        val wanted = groups.associateBy { it.id }
        // Cancel probers for groups that disappeared or lost their urltest policy.
        (proberJobs.keys - wanted.keys).forEach { id ->
            proberJobs.remove(id)?.job?.cancel()
            prober.invalidatePendingSelection(id)
        }
        // Refresh only the inputs used by probing; timestamp, accounting and health changes must not
        // restart the interval and indefinitely postpone the next probe. Each pass reads health itself.
        wanted.forEach { (id, group) ->
            val previous = proberJobs[id]
            if (previous == null || !previous.job.isActive || previous.policyChanged(group)) {
                // Cancel first: the old loop must not acquire a fresh valid snapshot
                // in the interval between invalidation and cancellation.
                previous?.job?.cancel()
                prober.invalidatePendingSelection(id)
                proberJobs[id] = RunningProbe(group, watcherScope.launch { prober.run(group, recoveryRequests) })
            }
        }
    }

    private data class RunningProbe(
        val group: ProxyGroup,
        val job: Job,
    ) {
        fun policyChanged(updated: ProxyGroup): Boolean =
            group.members != updated.members || group.failover != updated.failover ||
                group.cloudflareMemberIds != updated.cloudflareMemberIds
    }

    private companion object {
        const val MinMembers = 2
    }
}
