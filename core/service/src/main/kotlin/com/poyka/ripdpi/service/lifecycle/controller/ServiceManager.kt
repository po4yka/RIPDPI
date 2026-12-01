package com.poyka.ripdpi.service.lifecycle.controller

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.poyka.ripdpi.data.runtime.BootSessionStateStore
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.withLock

interface ServiceController :
    ServiceUserCommands,
    ServiceRecoveryCommands,
    ServiceTransportMaintenance {
    fun preflight(mode: Mode): ServiceStartPreflightResult
}

interface ServiceUserCommands {
    suspend fun prepareStart(mode: Mode): com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt

    suspend fun prepareStop(): com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt

    suspend fun prepareStopIfCurrent(
        expected: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt?

    fun startProfileActivation(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt,
    ): ServiceStartResult

    suspend fun start(mode: Mode): ServiceStartResult

    fun startPrepared(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
    ): ServiceStartResult

    fun stopPrepared(receipt: com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt): Boolean

    fun finishOwnedRuntime(receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt): Boolean

    suspend fun stop()
}

interface ServiceRecoveryCommands {
    suspend fun captureRuntimeSnapshot(): com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot

    suspend fun authorizeBootPolicyStart(
        mode: Mode,
        expected: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?

    fun startBootPolicy(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
    ): ServiceStartResult

    /**
     * Boot/package-replacement recovery start; unlike [ServiceUserCommands.start],
     * this is not a newer explicit user intent.
     */
    fun startForBootRecovery(
        mode: Mode,
        broadcastAction: String,
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult

    /** UI-visible fallback after process death; distinct from a user start. */
    fun startForProcessDeathRecovery(
        mode: Mode,
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult

    /** Internal diagnostics resume that must not replace explicit user intent. */
    fun startForDiagnostics(
        mode: Mode,
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult

    /** Internal diagnostics pause that must not replace explicit user intent. */
    fun stopForDiagnostics(reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot)

    /** Reconcile a user Stop after a diagnostics resume raced it. */
    fun stopForDiagnosticsCompensation(reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot)
}

interface ServiceTransportMaintenance {
    /** Recompose the active VPN transport without accepting a user Stop or releasing the TUN barrier. */
    fun restartVpnForTransportFailover(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
    ): ServiceStartResult

    /** Ask a running VPN service to refresh its cached Android lockdown state. */
    fun refreshHardKillSwitchState() = Unit
}

interface StartupFallbackController {
    /** Capture the user-intent generation that owns a potential startup fallback. */
    fun captureStartupFallbackLease(): StartupFallbackLease

    /** Start a fallback only while no newer explicit Start or Stop supersedes [lease]. */
    suspend fun startVpnForStartupFallback(lease: StartupFallbackLease): StartupFallbackDispatchResult
}

/** Explicit profile activation, distinct from automatic transport failover and ordinary Start. */
interface VpnTransportActivationController {
    fun startVpnTransport(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    ): ServiceStartResult
}

interface StartupFallbackLease

sealed interface StartupFallbackDispatchResult {
    data object Superseded : StartupFallbackDispatchResult

    data class Dispatched(
        val startResult: ServiceStartResult,
        val continuationLease: StartupFallbackLease,
    ) : StartupFallbackDispatchResult
}

internal const val hardKillSwitchRefreshBroadcastAction =
    "com.poyka.ripdpi.action.REFRESH_HARD_KILL_SWITCH"

sealed interface ServiceStartResult {
    val mode: Mode

    data class Accepted(
        val receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
    ) : ServiceStartResult {
        override val mode: Mode get() = receipt.mode
    }

    data class MaintenanceAccepted(
        override val mode: Mode,
    ) : ServiceStartResult

    data class Rejected(
        override val mode: Mode,
        val reason: ServiceStartRejectionReason,
    ) : ServiceStartResult
}

sealed interface ServiceStartRejectionReason {
    data object PausePending : ServiceStartRejectionReason

    data object Superseded : ServiceStartRejectionReason

    data object NotificationsPermissionMissing : ServiceStartRejectionReason

    data object VpnConsentMissing : ServiceStartRejectionReason

    data object DnsSettingsUpdatePending : ServiceStartRejectionReason

    data class ForegroundServiceBlocked(
        val message: String?,
    ) : ServiceStartRejectionReason
}

interface ForegroundServiceStarter {
    fun startForegroundService(
        context: Context,
        intent: Intent,
    )
}

/** Serializes service start/stop intent decisions that must have a single winner. */
@Singleton
class ServiceIntentArbiter
    @Inject
    constructor(
        private val pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
    ) {
        private val lock = ReentrantLock()
        private var explicitUserIntentRecorded = false
        private var userIntentGeneration = 0L
        private val explicitGenerationState = MutableStateFlow(0L)
        val explicitUserIntentGeneration = explicitGenerationState.asStateFlow()
        private var doqSaveInProgress = false
        private val pendingVpnStarts = mutableSetOf<Long>()
        private var vpnStartGeneration = 0L

        fun dispatchExplicit(
            receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
        ): ServiceDispatchLease? =
            lock.withLock {
                if (!pauseAuthority.isCurrent(receipt)) return@withLock null
                explicitUserIntentRecorded = true
                userIntentGeneration = Math.addExact(userIntentGeneration, 1)
                explicitGenerationState.value = userIntentGeneration
                ServiceDispatchLease(receipt, userIntentGeneration)
            }

        fun isCurrent(lease: ServiceDispatchLease): Boolean =
            lock.withLock {
                userIntentGeneration == lease.processGeneration && pauseAuthority.isCurrent(lease.durable)
            }

        fun durableReference() = pauseAuthority.reference()

        fun durableSnapshot() = pauseAuthority.snapshotAuthority()

        fun isDurableCurrent(reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef) =
            pauseAuthority.reference() == reference

        val durableIntentStates get() = pauseAuthority.states

        /** The lease covers the entire suspend DataStore update, while start dispatch remains synchronous. */
        fun tryReserveDoqSave(canSave: () -> Boolean): AutoCloseable? =
            lock.withLock {
                if (doqSaveInProgress || pendingVpnStarts.isNotEmpty() || !canSave()) return@withLock null
                doqSaveInProgress = true
                val closed = AtomicBoolean(false)
                AutoCloseable {
                    if (closed.compareAndSet(false, true)) lock.withLock { doqSaveInProgress = false }
                }
            }

        fun dispatchVpnStart(action: () -> ServiceStartResult): ServiceStartResult =
            lock.withLock {
                if (doqSaveInProgress) {
                    return@withLock ServiceStartResult.Rejected(
                        Mode.VPN,
                        ServiceStartRejectionReason.DnsSettingsUpdatePending,
                    )
                }
                vpnStartGeneration += 1
                val generation = vpnStartGeneration
                pendingVpnStarts += generation
                var accepted = false
                try {
                    action().also { accepted = it is ServiceStartResult.Accepted }
                } finally {
                    if (!accepted) pendingVpnStarts -= generation
                }
            }

        fun captureVpnStartGeneration(): Long = lock.withLock { vpnStartGeneration }

        fun completeVpnStart(generation: Long) {
            lock.withLock { pendingVpnStarts -= generation }
        }

        fun <T> serialize(block: () -> T): T = lock.withLock(block)

        fun <T> userStart(
            action: () -> T,
            isAccepted: (T) -> Boolean,
        ): T =
            lock.withLock {
                val previousRecorded = explicitUserIntentRecorded
                val previousGeneration = userIntentGeneration
                explicitUserIntentRecorded = true
                userIntentGeneration += 1
                var accepted = false
                try {
                    action().also { accepted = isAccepted(it) }
                } finally {
                    if (!accepted) {
                        explicitUserIntentRecorded = previousRecorded
                        userIntentGeneration = previousGeneration
                    }
                    explicitGenerationState.value = userIntentGeneration
                }
            }

        fun userStop(action: () -> Unit) {
            lock.withLock {
                explicitUserIntentRecorded = true
                userIntentGeneration += 1
                explicitGenerationState.value = userIntentGeneration
                action()
            }
        }

        /** Invalidates only the caller's still-current dispatch, preserving later explicit user intents. */
        fun cancelIfCurrent(generation: Long): Boolean =
            lock.withLock {
                if (generation != userIntentGeneration) return@withLock false
                explicitUserIntentRecorded = true
                userIntentGeneration += 1
                explicitGenerationState.value = userIntentGeneration
                true
            }

        fun explicitUserStartGuard(
            generation: Long,
            durable: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
        ): ExplicitUserStartGuard = ExplicitUserStartGuard(this, generation, durable)

        fun captureExplicitUserIntentGeneration(): Long = lock.withLock { userIntentGeneration }

        fun <T> runIfExplicitUserIntentCurrent(
            generation: Long,
            action: () -> T,
        ): T? =
            lock.withLock {
                if (generation == userIntentGeneration) action() else null
            }

        fun <T> recovery(action: () -> T): T? =
            lock.withLock {
                if (explicitUserIntentRecorded) null else action()
            }
    }

/** Records a service-side accepted user Stop before its asynchronous teardown. */
@Singleton
class AcceptedUserStopRecorder
    @Inject
    constructor(
        private val bootSessionStateStore: BootSessionStateStore,
        private val runtimeResumeIntentTracker: RuntimeResumeIntentTracker,
        private val serviceIntentArbiter: ServiceIntentArbiter,
        private val profileRecovery: com.poyka.ripdpi.data.ProfileMutationRecoveryAccess,
        private val pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
    ) {
        internal suspend fun record(
            command: AcceptedServiceStop,
        ): com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef? =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                profileRecovery.readRecovered {
                    serviceIntentArbiter.runIfExplicitUserIntentCurrent(command.processGeneration) {
                        val reference =
                            when (command) {
                                is AcceptedServiceStop.Prepared -> {
                                    command.reference.takeIf(
                                        serviceIntentArbiter::isDurableCurrent,
                                    )
                                }

                                is AcceptedServiceStop.Notification -> {
                                    pauseAuthority.reserveStop().authority
                                }
                            } ?: return@runIfExplicitUserIntentCurrent null
                        recordState()
                        reference
                    }
                }
            }

        private fun recordState() {
            bootSessionStateStore.setWasRunningAtUpdate(false)
            runtimeResumeIntentTracker.recordAcceptedStop()
        }
    }

@Singleton
class ContextCompatForegroundServiceStarter
    @Inject
    constructor() : ForegroundServiceStarter {
        override fun startForegroundService(
            context: Context,
            intent: Intent,
        ) {
            ContextCompat.startForegroundService(context, intent)
        }
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class ForegroundServiceStarterModule {
    @Binds
    @Singleton
    abstract fun bindForegroundServiceStarter(starter: ContextCompatForegroundServiceStarter): ForegroundServiceStarter
}

data class ServiceDispatchLease(
    val durable: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    val processGeneration: Long,
)
