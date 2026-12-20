package com.poyka.ripdpi.services

import android.content.Intent
import com.poyka.ripdpi.data.ProfileMutationRecoveryAccess
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.PauseFailure
import com.poyka.ripdpi.data.runtime.state.PauseIntent
import com.poyka.ripdpi.data.runtime.state.PausePhase
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.command.PauseResumeAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCommandStartAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.controller.ServiceDispatchLease
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.isServiceRecoveryStartAction
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.service.vpn.killswitch.LiveVpnLockdownReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** An alarm is a wake-up signal, never an exemption permitting a new foreground service. */
@Singleton
class TimedPauseController
    @Inject
    constructor(
        private val platform: PausePlatform,
        private val authority: PauseIntentAuthority,
        private val recovery: ProfileMutationRecoveryAccess,
        private val stateStore: ServiceStateStore,
        private val lockdown: LiveVpnLockdownReader,
        private val intentArbiter: ServiceIntentArbiter,
    ) {
        private val commands = Mutex()
        private val ownersLock = Any()
        private var owner: PausedServiceHost? = null
        private var ownerObserver: kotlinx.coroutines.Job? = null
        private val cleanupState = kotlinx.coroutines.flow.MutableStateFlow<PauseIntent?>(null)
        val cleanupPending: kotlinx.coroutines.flow.StateFlow<PauseIntent?> = cleanupState

        internal fun attach(host: PausedServiceHost) =
            synchronized(ownersLock) {
                ownerObserver?.cancel()
                owner = host
                ownerObserver =
                    host.scope.launch(Dispatchers.IO) {
                        var previous = authority.snapshot()
                        authority.states
                            .map {
                                it?.copy(
                                    profileUtility =
                                        com.poyka.ripdpi.data.runtime.state.ProfileUtilityState
                                            .empty(),
                                )
                            }.distinctUntilChanged()
                            .collect { state ->
                                val old = previous
                                previous = state?.pause
                                if (old != null && state?.pause == null && state?.generation != old.generation) {
                                    platform.cancelAlarm(old)
                                    if (authority.snapshot() == null &&
                                        authority.reference().generation == state?.generation
                                    ) {
                                        platform.setBootEnabled(false)
                                        host.discardIdleShell(old)
                                    }
                                }
                            }
                    }
            }

        internal fun detach(identity: Any) =
            synchronized(ownersLock) {
                if (owner?.identity === identity) {
                    ownerObserver?.cancel()
                    ownerObserver = null
                    owner = null
                }
            }

        fun canPause(): Boolean {
            val (status, mode) = stateStore.status.value
            return status == AppStatus.Running && authority.isInitialized() && authority.snapshot() == null &&
                cleanupState.value?.generation != authority.reference().generation &&
                liveHost()?.mode == mode &&
                (mode != Mode.VPN || lockdown.read().status == AndroidHardKillSwitchStatus.NOT_ENABLED)
        }

        suspend fun pause(durationMillis: Long) {
            val expected = authority.snapshotAuthority()
            val expectedStatus = stateStore.status.value
            val host = checkNotNull(liveHost())
            withContext(Dispatchers.IO) {
                commands.withLock {
                    val intent =
                        recovery.readRecovered {
                            intentArbiter.serialize {
                                check(
                                    canPause() && liveHost()?.identity === host.identity &&
                                        stateStore.status.value == expectedStatus,
                                ) { "Connection cannot currently pause" }
                                authority.begin(host.mode, durationMillis, expected).also {
                                    intentArbiter.userStop {}
                                }
                            }
                        }
                    if (!authority.isCurrent(intent)) return@withLock
                    platform.setBootEnabled(true)
                    // Persistence is now proved. ViewModel cancellation cannot abandon
                    // partially released native ownership.
                    withContext(NonCancellable) {
                        val release =
                            try {
                                host.release(intent)
                            } catch (_: Exception) {
                                RuntimeStopOutcome.CleanupPending
                            }
                        when (release) {
                            RuntimeStopOutcome.FullyReleased -> {
                                if (authority.transition(intent, PausePhase.Paused, null)) {
                                    schedule(intent)
                                    host.showPaused(checkNotNull(authority.snapshot()))
                                } else {
                                    host.discardIdleShell(intent)
                                }
                            }

                            RuntimeStopOutcome.CleanupPending -> {
                                authority.transition(intent, PausePhase.CleanupPending, null)
                                host.showPaused(checkNotNull(authority.snapshot()))
                            }

                            RuntimeStopOutcome.Superseded -> {
                                Unit
                            }
                        }
                    }
                }
            }
        }

        /** Foreground UI action: may reconstruct a minimal foreground shell under normal Android eligibility. */
        suspend fun resumeNow() {
            val intent = authority.snapshot() ?: return
            resumeBound(intent)
        }

        private suspend fun resumeBound(intent: PauseIntent) {
            if (!authority.isCurrent(intent)) return
            val host = liveHost()
            if (host != null) {
                resume(host, intent, true)
            } else {
                startPausedService(intent, PauseStart.UserResume)
            }
        }

        private fun startPausedService(
            intent: PauseIntent,
            reason: PauseStart,
        ) {
            try {
                platform.startPausedService(intent, reason)
            } catch (_: IllegalStateException) {
                authority.transition(intent, PausePhase.Deferred, PauseFailure.BackgroundRestricted)
            }
        }

        /** Generation is invalidated before the shell is stopped; stale alarms become harmless. */
        suspend fun stop(): RuntimeStopOutcome = stopBound(null)

        private suspend fun stopBound(expected: PauseIntent?): RuntimeStopOutcome =
            withContext(Dispatchers.IO) {
                val reserved =
                    recovery.readRecovered {
                        val current =
                            authority.snapshot() ?: cleanupState.value?.takeIf {
                                authority.reference().generation == it.generation
                            } ?: return@readRecovered null
                        if (expected != null &&
                            (current.generation != expected.generation || current.token != expected.token)
                        ) {
                            return@readRecovered null
                        }
                        val receipt =
                            if (authority.snapshot() != null) {
                                authority.cancelMatchingPause(current)
                            } else {
                                authority.cancelMatchingCleanup(current.reference)
                            }
                        receipt?.let {
                            val pending =
                                current.copy(
                                    generation = it.authority.generation,
                                    token =
                                        java.util.UUID
                                            .randomUUID()
                                            .toString(),
                                    phase = PausePhase.CleanupPending,
                                    failure = null,
                                )
                            cleanupState.value = pending
                            Triple(current, it, pending)
                        }
                    }
                        ?: return@withContext if (expected ==
                            null
                        ) {
                            RuntimeStopOutcome.FullyReleased
                        } else {
                            RuntimeStopOutcome.Superseded
                        }
                val lease =
                    intentArbiter.dispatchExplicit(reserved.second)
                        ?: return@withContext RuntimeStopOutcome.Superseded
                platform.cancelAlarm(reserved.first)
                if (!intentArbiter.isCurrent(lease)) return@withContext RuntimeStopOutcome.Superseded
                platform.setBootEnabled(false)
                val pending = reserved.third
                val host = liveHost()
                if (host == null) {
                    cleanupState.compareAndSet(pending, null)
                    return@withContext RuntimeStopOutcome.FullyReleased
                }
                host.showPaused(pending)
                val outcome =
                    withContext(NonCancellable) {
                        try {
                            host.stopShell(lease)
                        } catch (_: IllegalStateException) {
                            RuntimeStopOutcome.CleanupPending
                        }
                    }
                if (!intentArbiter.isCurrent(lease)) {
                    cleanupState.compareAndSet(pending, null)
                    return@withContext RuntimeStopOutcome.Superseded
                }
                when (outcome) {
                    RuntimeStopOutcome.CleanupPending -> host.showPaused(pending)
                    RuntimeStopOutcome.FullyReleased -> cleanupState.compareAndSet(pending, null)
                    RuntimeStopOutcome.Superseded -> cleanupState.compareAndSet(pending, null)
                }
                outcome
            }

        /** Process-local evidence of retained resources; it never creates an eligible resume lease. */
        internal fun retainPartialCleanup(host: PausedServiceHost) {
            val current = authority.snapshot()
            val projection =
                current?.copy(phase = PausePhase.CleanupPending, failure = null) ?: PauseIntent(
                    generation = authority.reference().generation,
                    token =
                        java.util.UUID
                            .randomUUID()
                            .toString(),
                    mode = host.mode.preferenceValue,
                    createdWallMillis = System.currentTimeMillis(),
                    createdElapsedMillis = android.os.SystemClock.elapsedRealtime(),
                    deadlineWallMillis = System.currentTimeMillis(),
                    deadlineElapsedMillis = android.os.SystemClock.elapsedRealtime(),
                    bootCount = 0,
                    phase = PausePhase.CleanupPending,
                    failure = null,
                )
            cleanupState.value = projection
            host.showPaused(projection)
        }

        internal fun handleShellStart(
            host: PausedServiceHost,
            command: Intent?,
        ): Boolean {
            val intent = authority.snapshot()
            val recoveryCommand = command?.action == PauseRestoreAction || isServiceRecoveryStartAction(command?.action)
            return if (intent == null || Mode.fromString(intent.mode) != host.mode || !recoveryCommand) {
                false
            } else {
                attach(host)
                host.showPaused(intent)
                host.scope.launch(Dispatchers.IO) {
                    recovery.recover()
                    commands.withLock {
                        if (!authority.isCurrent(intent)) return@withLock
                        when (intent.phase) {
                            PausePhase.Releasing, PausePhase.Resuming -> {
                                authority.transition(
                                    intent,
                                    PausePhase.Deferred,
                                    PauseFailure.RuntimeRejected,
                                )
                            }

                            PausePhase.CleanupPending -> {
                                authority.transition(
                                    intent,
                                    PausePhase.Deferred,
                                    PauseFailure.RuntimeRejected,
                                )
                            }

                            else -> {}
                        }
                        val current = authority.snapshot() ?: return@withLock
                        val remaining = authority.remainingMillis(current)
                        when {
                            command?.action == PauseRestoreAction && command.data == pauseIdentity(current) -> {
                                resumeLocked(host, current, true)
                            }

                            platform.wasUserStopped(current) -> {
                                authority.transition(current, PausePhase.Deferred, PauseFailure.UserStopped)
                            }

                            remaining == null -> {
                                authority.transition(
                                    current,
                                    PausePhase.Deferred,
                                    PauseFailure.ClockChanged,
                                )
                            }

                            remaining == 0L -> {
                                resumeLocked(host, current, false)
                            }

                            else -> {
                                schedule(current)
                            }
                        }
                        authority.snapshot()?.let(host.showPaused)
                    }
                }
                true
            }
        }

        internal suspend fun receive(command: Intent) {
            val intent = authority.snapshot() ?: cleanupState.value ?: return
            if (command.data != pauseIdentity(intent)) return
            when (command.action) {
                PauseStopAction -> {
                    stopBound(intent)
                }

                PauseResumeAction -> {
                    resumeBound(intent)
                }

                PauseAlarmAction -> {
                    val host = liveHost()
                    if (host == null) {
                        authority.transition(intent, PausePhase.Deferred, PauseFailure.BackgroundRestricted)
                    } else {
                        host.scope.launch(Dispatchers.IO) { resume(host, intent, false) }
                    }
                }
            }
        }

        private suspend fun resume(
            host: PausedServiceHost,
            intent: PauseIntent,
            immediate: Boolean,
        ) {
            recovery.recover()
            commands.withLock { resumeLocked(host, intent, immediate) }
        }

        private suspend fun resumeLocked(
            host: PausedServiceHost,
            intent: PauseIntent,
            immediate: Boolean,
        ) {
            if (liveHost()?.identity !== host.identity || !authority.isCurrent(intent)) return
            val mode = Mode.fromString(intent.mode)
            val failure =
                when {
                    platform.wasUserStopped(intent) && !immediate -> PauseFailure.UserStopped

                    mode == Mode.VPN && platform.vpnConsentRequired() -> PauseFailure.ConsentRequired

                    mode == Mode.VPN &&
                        lockdown.read().status != AndroidHardKillSwitchStatus.NOT_ENABLED -> PauseFailure.Lockdown

                    else -> null
                }
            val activation = if (failure == null) authority.claimResume(intent, immediate) else null
            if (failure != null) {
                authority.transition(intent, PausePhase.Deferred, failure)
            } else if (activation != null) {
                authority.snapshot()?.let(host.showPaused)
                platform.cancelAlarm(intent)
                try {
                    kotlinx.coroutines.coroutineScope {
                        val ownerJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                        val watcher =
                            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                authority.states.first { it?.generation != intent.generation }
                                ownerJob?.cancel(CancellationException("Resume intent superseded"))
                            }
                        try {
                            withContext(
                                PauseResumeAuthority(authority, intent) +
                                    RuntimeCommandStartAuthority(
                                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                                            .Resume(intent, activation),
                                    ),
                            ) { host.resume(intent) }
                        } finally {
                            watcher.cancel()
                        }
                    }
                    if (authority.isCurrent(
                            intent,
                        )
                    ) {
                        authority.transition(intent, PausePhase.Deferred, PauseFailure.RuntimeRejected)
                    }
                } catch (cancelled: CancellationException) {
                    withContext(
                        NonCancellable,
                    ) { authority.transition(intent, PausePhase.Deferred, PauseFailure.RuntimeRejected) }
                    throw cancelled
                } catch (_: IllegalStateException) {
                    authority.transition(intent, PausePhase.Deferred, PauseFailure.RuntimeRejected)
                }
            }
            authority.snapshot()?.let(host.showPaused) ?: platform.setBootEnabled(false)
        }

        internal suspend fun restoreAfterBoot(action: String?) {
            val reason =
                when (action) {
                    Intent.ACTION_BOOT_COMPLETED -> PauseStart.Boot
                    Intent.ACTION_MY_PACKAGE_REPLACED -> PauseStart.PackageReplaced
                    else -> return
                }
            recovery.recover()
            val intent = authority.snapshot()
            when {
                intent == null -> {
                    platform.setBootEnabled(false)
                }

                platform.wasUserStopped(intent) -> {
                    authority.transition(intent, PausePhase.Deferred, PauseFailure.UserStopped)
                }

                else -> {
                    startPausedService(intent, reason)
                }
            }
        }

        private fun schedule(intent: PauseIntent) {
            authority.remainingMillis(intent)?.let { platform.schedule(intent, it) }
        }

        private fun liveHost(): PausedServiceHost? = synchronized(ownersLock) { owner }
    }

/** This host exists independently from native session graphs. */
internal class PausedServiceHost(
    val identity: Any,
    val mode: Mode,
    val scope: CoroutineScope,
    val release: suspend (PauseIntent) -> RuntimeStopOutcome,
    val resume: suspend (PauseIntent) -> Unit,
    val showPaused: (PauseIntent) -> Unit,
    val stopShell: suspend (ServiceDispatchLease) -> RuntimeStopOutcome,
    val discardIdleShell: suspend (PauseIntent) -> Unit,
)
