package com.poyka.ripdpi.services

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopDisposition
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.command.ServiceStopProvenanceRecorder
import com.poyka.ripdpi.service.lifecycle.controller.AcceptedUserStopRecorder
import com.poyka.ripdpi.service.lifecycle.controller.ExplicitUserStartGuard
import com.poyka.ripdpi.service.lifecycle.controller.HardKillSwitchRefreshBroadcastLifecycle
import com.poyka.ripdpi.service.lifecycle.controller.HardKillSwitchRefreshLifecycle
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellDelegate
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellIntentCallbacks
import com.poyka.ripdpi.service.lifecycle.controller.TransportFailoverCommandHandler
import com.poyka.ripdpi.service.lifecycle.controller.allowsServiceStop
import com.poyka.ripdpi.service.lifecycle.controller.diagnosticsStopAction
import com.poyka.ripdpi.service.lifecycle.controller.isServiceRecoveryStartAction
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.protect.VpnNativeProtectRegistration
import com.poyka.ripdpi.service.protect.VpnProtectSocketServer
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceSessionCleanup
import com.poyka.ripdpi.service.runtime.wiring.ServiceSessionStateInitializer
import com.poyka.ripdpi.service.runtime.wiring.VpnServiceSessionComponentBuilder
import com.poyka.ripdpi.service.runtime.wiring.VpnServiceSessionEntryPoint
import com.poyka.ripdpi.service.session.VpnServiceSessionComponent
import dagger.hilt.EntryPoints
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Provider

internal class VpnServiceSessionLifecycle(
    private val service: RipDpiVpnService,
    private val sessionComponentBuilderProvider: Provider<VpnServiceSessionComponentBuilder>,
    private val activeProtectSocketPathProvider: ActiveProtectSocketPathProvider,
    private val runtimeResumeIntentTracker: RuntimeResumeIntentTracker,
    private val serviceIntentArbiter: ServiceIntentArbiter,
    private val acceptedUserStopRecorder: AcceptedUserStopRecorder,
    private val transportFailoverApplyTracker: TransportFailoverApplyTracker,
    private val serviceStopProvenanceRecorder: ServiceStopProvenanceRecorder,
    private val beforeUserStart: suspend (ExplicitUserStartGuard) -> Unit = {},
    private val recoverProfileMutations: suspend () -> Unit = {},
    private val awaitRecoveryUnderlay: suspend () -> Unit = {},
    private val hardKillSwitchRefreshBroadcastLifecycle: HardKillSwitchRefreshLifecycle =
        HardKillSwitchRefreshBroadcastLifecycle(
            context = service,
            ownerScope = service.serviceScope,
            onRefreshState = service::refreshHardKillSwitchState,
            onRefreshNotification = service::refreshForegroundNotification,
        ),
) {
    private var sessionComponent: VpnServiceSessionComponent? = null
    private var stateInitializer: ServiceSessionStateInitializer? = null
    private var sessionStateStore: ServiceStateStore? = null
    private var coordinator: VpnServiceRuntimeCoordinator? = null
    private var protectSocketServer: VpnProtectSocketServer? = null
    private val cleanup = VpnServiceSessionCleanup()
    private val nativeProtectLease = VpnNativeProtectRegistration.Lease()
    private var protectPathLease: ActiveProtectSocketPathProvider.Lease? = null
    private val intentCallbacks =
        ServiceShellIntentCallbacks(
            acceptedStart = runtimeResumeIntentTracker::recordAcceptedStart,
            acceptedStop = acceptedUserStopRecorder::record,
        )

    fun createShellDelegate(): ServiceShellDelegate {
        hardKillSwitchRefreshBroadcastLifecycle.start()
        return runCatching {
            val entryPoint = createSessionEntryPoint()
            val initializer = entryPoint.stateInitializer()
            stateInitializer = initializer
            val stateStore = initializer.initialize(Mode.VPN)
            sessionStateStore = stateStore
            val runtimeCoordinator = entryPoint.coordinator()
            val socketServer = entryPoint.protectSocketServer()
            coordinator = runtimeCoordinator
            protectSocketServer = socketServer
            val protectionFailure =
                runCatching {
                    establishProtectPath(
                        startProtectSocketServer = socketServer::start,
                        advertiseProtectPath = {
                            protectPathLease =
                                activeProtectSocketPathProvider.set(
                                    socketServer.socketPath,
                                    service::protect,
                                )
                        },
                        registerNativeProtect = ::registerNativeProtection,
                        rollbackProtection = ::cleanupNativeProtect,
                    )
                }.exceptionOrNull()
            if (protectionFailure != null) {
                throw protectionFailure
            }
            ServiceShellDelegate(
                serviceScope = service.serviceScope,
                serviceIntentArbiter = serviceIntentArbiter,
                serviceLabel = "vpn",
                onStart = runtimeCoordinator::start,
                onStartWithId = { action, startId ->
                    if (isServiceRecoveryStartAction(action)) {
                        recoverProfileMutationsAndAwaitUnderlayThenStart(
                            recoverProfileMutations = recoverProfileMutations,
                            awaitRecoveryUnderlay = awaitRecoveryUnderlay,
                            startRuntime = { runtimeCoordinator.start(stopSelfStartId = startId) },
                        )
                    } else {
                        runtimeCoordinator.start(stopSelfStartId = startId)
                    }
                },
                onStop = { startId, provenance ->
                    serviceStopProvenanceRecorder.record(Mode.VPN, provenance)
                    runtimeCoordinator.stop(startId)
                },
                transportFailoverCommandHandler =
                    TransportFailoverCommandHandler(
                        restart = { requestId, expectedTarget ->
                            runtimeCoordinator.restartAfterTransportFailover(requestId, expectedTarget)
                        },
                        reject = transportFailoverApplyTracker::cancel,
                        activate = runtimeCoordinator::activateTransport,
                    ),
                beforeUserStart = beforeUserStart,
                shouldPrepareUserStart = {
                    stateStore.status.value.first != AppStatus.Running
                },
                isStopAllowed = { action ->
                    (action != diagnosticsStopAction || stateStore.status.value.first != AppStatus.Blocked) &&
                        service.refreshHardKillSwitchState().allowsServiceStop(action)
                },
                intentCallbacks = intentCallbacks,
                isCompensatingStopCurrent = runtimeResumeIntentTracker::isCurrentIntentStopped,
                onRevoke = { revokeSession(runtimeCoordinator) },
            )
        }.onFailure {
            // ActiveSessionOwnership retains this lifecycle until destroy confirms cleanup.
            hardKillSwitchRefreshBroadcastLifecycle.close()
        }.getOrThrow()
    }

    suspend fun hasRuntimeSession(): Boolean = coordinator?.hasRuntimeSession() == true

    suspend fun startForPauseResume() {
        checkNotNull(coordinator).start()
    }

    fun closeRefreshReceiver() {
        hardKillSwitchRefreshBroadcastLifecycle.close()
    }

    suspend fun releaseRetainingShell(guard: RuntimeStopGuard): RuntimeStopOutcome {
        val current = coordinator
        return if (current == null) {
            RuntimeStopOutcome.FullyReleased
        } else {
            val outcome = current.stop(guard = guard, disposition = RuntimeStopDisposition.RetainPausedShell)
            if (outcome == RuntimeStopOutcome.Superseded) return outcome
            protectPathLease?.let(activeProtectSocketPathProvider::closeProbeAdmission)
            if (outcome != RuntimeStopOutcome.FullyReleased) {
                outcome
            } else {
                try {
                    cleanup.destroySession(current::onDestroy, ::cleanupNativeProtect)
                    hardKillSwitchRefreshBroadcastLifecycle.close()
                    closeSessionState()
                    clearSessionReferences()
                    RuntimeStopOutcome.FullyReleased
                } catch (_: IllegalStateException) {
                    RuntimeStopOutcome.CleanupPending
                }
            }
        }
    }

    fun destroy() {
        protectPathLease?.let(activeProtectSocketPathProvider::closeProbeAdmission)
        hardKillSwitchRefreshBroadcastLifecycle.close()
        val runtimeCoordinator = coordinator
        cleanup.destroyRunningSession(
            stopRuntime = { runtimeCoordinator?.stop() ?: RuntimeStopOutcome.FullyReleased },
            destroyCoordinator = { runtimeCoordinator?.onDestroy() },
            cleanupSocketProtection = ::cleanupNativeProtect,
            timeoutMillis = DESTROY_TIMEOUT_MS,
        )
        closeSessionState()
        clearSessionReferences()
    }

    val stateStore: ServiceStateStore
        get() = checkNotNull(sessionStateStore) { "VPN service session has not been created" }

    private fun closeSessionState() {
        if (service.permissionRevoked) {
            stateInitializer?.close(Sender.VPN, FailureReason.PermissionLost("VPN"))
        } else {
            stateInitializer?.close()
        }
    }

    private fun clearSessionReferences() {
        protectSocketServer = null
        coordinator = null
        sessionStateStore = null
        stateInitializer = null
        sessionComponent = null
    }

    private suspend fun revokeSession(runtimeCoordinator: VpnServiceRuntimeCoordinator) {
        protectPathLease?.let(activeProtectSocketPathProvider::closeProbeAdmission)
        cleanup.revokeSession(
            stopRuntime = runtimeCoordinator::stop,
            destroyCoordinator = runtimeCoordinator::onDestroy,
            cleanupSocketProtection = ::cleanupNativeProtect,
        )
        closeSessionState()
    }

    private companion object {
        const val DESTROY_TIMEOUT_MS = 10_000L
    }

    private fun registerNativeProtection() {
        VpnNativeProtectRegistration.register(nativeProtectLease, service, service.underlyingNetworkBinder)
    }

    private fun cleanupNativeProtect() {
        withdrawProtectPath(
            withdrawProtectPath = {
                protectPathLease?.let(activeProtectSocketPathProvider::clear)
            },
            cleanupNativeProtect = {
                cleanup.cleanupNativeProtect(
                    unregisterNativeProtect = { VpnNativeProtectRegistration.unregister(nativeProtectLease) },
                    stopProtectSocketServer = { protectSocketServer?.stop() },
                )
            },
        )
    }

    private fun createSessionEntryPoint(): VpnServiceSessionEntryPoint {
        sessionComponent =
            sessionComponentBuilderProvider
                .get()
                .host(service)
                .vpnService(service)
                .build()
        return EntryPoints.get(checkNotNull(sessionComponent), VpnServiceSessionEntryPoint::class.java)
    }
}

internal suspend fun recoverProfileMutationsAndAwaitUnderlayThenStart(
    recoverProfileMutations: suspend () -> Unit,
    awaitRecoveryUnderlay: suspend () -> Unit,
    startRuntime: suspend () -> Unit,
    underlayTimeoutMillis: Long = RecoveryUnderlayTimeoutMs,
) {
    recoverProfileMutations()
    withTimeoutOrNull(underlayTimeoutMillis) { awaitRecoveryUnderlay() }
    startRuntime()
}

internal const val RecoveryUnderlayTimeoutMs = 3_000L

/**
 * Protect-path advertise ordering seam (session start).
 *
 * The protect socket server MUST be listening before the env path is advertised:
 * a relay helper that reads [ActiveProtectSocketPathProvider.current] fails closed
 * if the path is set but no server answers. So [startProtectSocketServer] runs
 * strictly before [advertiseProtectPath].
 *
 * Extracted only to pin this ordering in a unit test ([VpnServiceSessionLifecycleTest]);
 * the runtime effect is identical to the inline `start(); set(path)` it replaced.
 */
internal inline fun advertiseProtectPath(
    startProtectSocketServer: () -> Unit,
    advertiseProtectPath: () -> Unit,
) {
    startProtectSocketServer()
    advertiseProtectPath()
}

internal inline fun establishProtectPath(
    startProtectSocketServer: () -> Unit,
    advertiseProtectPath: () -> Unit,
    registerNativeProtect: () -> Unit,
    rollbackProtection: () -> Unit,
) {
    val failure =
        runCatching {
            advertiseProtectPath(startProtectSocketServer, advertiseProtectPath)
            registerNativeProtect()
        }.exceptionOrNull()
    if (failure != null) {
        runCatching(rollbackProtection)
            .exceptionOrNull()
            ?.let(failure::addSuppressed)
        throw failure
    }
}

/**
 * Protect-path withdraw ordering seam (session teardown / revoke / destroy).
 *
 * The env path MUST be withdrawn before the protect socket server stops, so a
 * relay helper never reads a stale path pointing at a dead UDS. So
 * [withdrawProtectPath] runs strictly before [cleanupNativeProtect] (which stops
 * the server).
 *
 * Extracted only to pin this ordering in a unit test ([VpnServiceSessionLifecycleTest]);
 * the runtime effect is identical to the inline `clear(); cleanupNativeProtect(...)`
 * it replaced.
 */
internal inline fun withdrawProtectPath(
    withdrawProtectPath: () -> Unit,
    cleanupNativeProtect: () -> Unit,
) {
    withdrawProtectPath()
    cleanupNativeProtect()
}
