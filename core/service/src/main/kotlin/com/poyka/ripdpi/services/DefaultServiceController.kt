package com.poyka.ripdpi.services

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.poyka.ripdpi.data.DiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.DiagnosticsScanRuntimeCoordinator
import com.poyka.ripdpi.data.runtime.BootSessionStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.startAction
import com.poyka.ripdpi.data.status.stopAction
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.lifecycle.controller.ForegroundServiceStarter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceAutomationController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceDispatchLease
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartPreflightResult
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.lifecycle.controller.ServiceUserCommands
import com.poyka.ripdpi.service.lifecycle.controller.StartupFallbackController
import com.poyka.ripdpi.service.lifecycle.controller.StartupFallbackDispatchResult
import com.poyka.ripdpi.service.lifecycle.controller.StartupFallbackLease
import com.poyka.ripdpi.service.lifecycle.controller.VpnTransportActivationController
import com.poyka.ripdpi.service.lifecycle.controller.bootRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.diagnosticsCompensatingStopAction
import com.poyka.ripdpi.service.lifecycle.controller.diagnosticsStartAction
import com.poyka.ripdpi.service.lifecycle.controller.diagnosticsStopAction
import com.poyka.ripdpi.service.lifecycle.controller.hardKillSwitchRefreshBroadcastAction
import com.poyka.ripdpi.service.lifecycle.controller.packageReplacedRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.processDeathRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.startupFallbackStartAction
import com.poyka.ripdpi.service.lifecycle.controller.transportActivationStartAction
import com.poyka.ripdpi.service.lifecycle.controller.transportFailoverRestartAction
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.runtime.coordinator.DefaultDiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectDispatch
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.Optional
import javax.inject.Inject
import javax.inject.Singleton

private data class UserIntentStartupFallbackLease(
    val generation: Long,
    val snapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
) : StartupFallbackLease

@Singleton
class DefaultServiceController private constructor(
    private val context: Context,
    private val serviceStateStore: ServiceStateStore,
    private val serviceIntentArbiter: ServiceIntentArbiter,
    private val pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
    private val appSettings: com.poyka.ripdpi.data.AppSettingsRepository,
    private val profileRecovery: com.poyka.ripdpi.data.ProfileMutationRecoveryAccess,
    runtimeResumeIntentTracker: RuntimeResumeIntentTracker,
    private val dispatch: ServiceControllerDispatch,
) : ServiceController,
    ServiceUserCommands by PreparedServiceUserCommands(
        dispatch,
        profileRecovery,
        pauseAuthority,
        serviceIntentArbiter,
        runtimeResumeIntentTracker,
    ),
    VpnTransportActivationController,
    StartupFallbackController,
    RunningReconnectDispatch {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        serviceStateStore: ServiceStateStore,
        serviceAutomationController: Optional<ServiceAutomationController>,
        foregroundServiceStarter: ForegroundServiceStarter,
        bootSessionStateStore: BootSessionStateStore,
        runtimeResumeIntentTracker: RuntimeResumeIntentTracker,
        serviceIntentArbiter: ServiceIntentArbiter,
        pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
        appSettings: com.poyka.ripdpi.data.AppSettingsRepository,
        profileRecovery: com.poyka.ripdpi.data.ProfileMutationRecoveryAccess,
    ) : this(
        context,
        serviceStateStore,
        serviceIntentArbiter,
        pauseAuthority,
        appSettings,
        profileRecovery,
        runtimeResumeIntentTracker,
        ServiceControllerDispatch(
            context,
            serviceStateStore,
            serviceAutomationController,
            foregroundServiceStarter,
            bootSessionStateStore,
            runtimeResumeIntentTracker,
            serviceIntentArbiter,
            pauseAuthority,
        ),
    )

    override suspend fun captureRuntimeSnapshot(): com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            profileRecovery.readRecovered { pauseAuthority.snapshotAuthority() }
        }

    override suspend fun authorizeBootPolicyStart(
        mode: Mode,
        expected: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            profileRecovery.readRecovered {
                if (!appSettings.snapshot().startOnBoot || preflight(mode) is ServiceStartPreflightResult.Rejected) {
                    null
                } else {
                    serviceIntentArbiter.recovery { pauseAuthority.authorizeBootPolicyStart(mode, expected) }
                }
            }
        }

    override fun startBootPolicy(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
    ): ServiceStartResult =
        dispatch.start(
            mode,
            bootRecoveryStartAction,
            dispatchLease = serviceIntentArbiter.dispatchExplicit(receipt),
            expectedDurableReference = receipt.authority,
        )

    override fun preflight(mode: Mode): ServiceStartPreflightResult =
        if (mode == Mode.VPN && VpnService.prepare(context) != null) {
            ServiceStartPreflightResult.Rejected(ServiceStartRejectionReason.VpnConsentMissing)
        } else {
            ServiceStartPreflightResult.Allowed
        }

    override fun stopIfCurrent(lease: ServiceDispatchLease): Boolean {
        if (!serviceIntentArbiter.isCurrent(lease)) return false
        dispatch.stop(stopAction, lease, lease.durable.authority, pauseAuthority.snapshotAuthority())
        return true
    }

    override fun startIfCurrent(
        mode: Mode,
        lease: ServiceDispatchLease,
    ): ServiceStartResult? {
        if (!serviceIntentArbiter.isCurrent(lease)) return null
        return dispatch.start(mode, startAction, dispatchLease = lease)
    }

    private fun dispatchRecoveryStart(
        mode: Mode,
        action: String,
        expected: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult =
        pauseAuthority.authorizeRecovery(mode, expected)?.let { receipt ->
            serviceIntentArbiter.dispatchExplicit(receipt)?.let { lease ->
                dispatch.start(mode, action, dispatchLease = lease, expectedDurableReference = receipt.authority)
            }
        } ?: ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)

    override fun startForBootRecovery(
        mode: Mode,
        broadcastAction: String,
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult =
        dispatchRecoveryStart(
            mode,
            if (broadcastAction == Intent.ACTION_BOOT_COMPLETED) {
                bootRecoveryStartAction
            } else {
                packageReplacedRecoveryStartAction
            },
            expected = reference,
        )

    override fun startVpnTransport(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    ): ServiceStartResult {
        val lease =
            serviceIntentArbiter.dispatchExplicit(receipt)
                ?: return ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.Superseded)
        return dispatch.start(Mode.VPN, transportActivationStartAction, requestId, expectedTarget, lease)
    }

    override fun startForProcessDeathRecovery(
        mode: Mode,
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult = dispatchRecoveryStart(mode, processDeathRecoveryStartAction, reference)

    override fun startForDiagnostics(
        mode: Mode,
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): ServiceStartResult = dispatchRecoveryStart(mode, diagnosticsStartAction, reference)

    override fun restartVpnForTransportFailover(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
    ): ServiceStartResult =
        dispatch.start(
            mode = Mode.VPN,
            action = transportFailoverRestartAction,
            transportFailoverRequestId = requestId,
            transportFailoverTarget = expectedTarget,
            expectedDurableReference = reference,
        )

    override fun captureStartupFallbackLease(): StartupFallbackLease =
        serviceIntentArbiter.serialize {
            UserIntentStartupFallbackLease(
                serviceIntentArbiter.captureExplicitUserIntentGeneration(),
                pauseAuthority.snapshotAuthority(),
            )
        }

    override suspend fun startVpnForStartupFallback(lease: StartupFallbackLease): StartupFallbackDispatchResult {
        val captured = lease as? UserIntentStartupFallbackLease ?: return StartupFallbackDispatchResult.Superseded
        val prepared =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                profileRecovery.readRecovered {
                    serviceIntentArbiter.runIfExplicitUserIntentCurrent(captured.generation) {
                        pauseAuthority.authorizeStartupFallback(captured.snapshot)?.let { receipt ->
                            serviceIntentArbiter.dispatchExplicit(receipt)?.let { dispatchLease ->
                                dispatchLease to
                                    UserIntentStartupFallbackLease(
                                        dispatchLease.processGeneration,
                                        pauseAuthority.snapshotAuthority(),
                                    )
                            }
                        }
                    }
                }
            }
        return if (prepared == null) {
            StartupFallbackDispatchResult.Superseded
        } else {
            StartupFallbackDispatchResult.Dispatched(
                dispatch.start(Mode.VPN, startupFallbackStartAction, dispatchLease = prepared.first),
                prepared.second,
            )
        }
    }

    override fun stopForDiagnostics(reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot) {
        if (pauseAuthority.snapshotAuthority() == reference) {
            dispatch.stop(diagnosticsStopAction, null, reference.reference, expectedSnapshot = reference)
        }
    }

    override fun stopForDiagnosticsCompensation(
        reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ) {
        if (pauseAuthority.snapshotAuthority() == reference) {
            dispatch.stop(diagnosticsCompensatingStopAction, null, reference.reference, expectedSnapshot = reference)
        }
    }

    override fun refreshHardKillSwitchState() {
        val (status, mode) = serviceStateStore.status.value
        if ((status != AppStatus.Running && status != AppStatus.Blocked) || mode != Mode.VPN) {
            return
        }
        context.sendBroadcast(
            Intent(hardKillSwitchRefreshBroadcastAction).setPackage(context.packageName),
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ServiceControllerModule {
    @Binds
    @Singleton
    abstract fun bindRunningReconnectDispatch(controller: DefaultServiceController): RunningReconnectDispatch

    @Binds
    @Singleton
    abstract fun bindVpnTransportActivationController(
        serviceController: DefaultServiceController,
    ): VpnTransportActivationController

    @Binds
    @Singleton
    abstract fun bindServiceController(serviceController: DefaultServiceController): ServiceController

    @Binds
    @Singleton
    abstract fun bindStartupFallbackController(serviceController: DefaultServiceController): StartupFallbackController
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DiagnosticsRuntimeCoordinatorModule {
    @Binds
    @Singleton
    abstract fun bindDiagnosticsRuntimeCoordinator(
        coordinator: DefaultDiagnosticsRuntimeCoordinator,
    ): DiagnosticsRuntimeCoordinator

    @Binds
    @Singleton
    abstract fun bindDiagnosticsScanRuntimeCoordinator(
        coordinator: DefaultDiagnosticsRuntimeCoordinator,
    ): DiagnosticsScanRuntimeCoordinator
}
