package com.poyka.ripdpi.services

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.VpnService
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.runtime.BootSessionStateStore
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.startAction
import com.poyka.ripdpi.data.status.stopAction
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.lifecycle.command.stampRuntimeActivation
import com.poyka.ripdpi.service.lifecycle.command.stampRuntimeStop
import com.poyka.ripdpi.service.lifecycle.controller.ForegroundServiceStarter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceAutomationController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceDispatchLease
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.lifecycle.controller.ServiceUserCommands
import com.poyka.ripdpi.service.lifecycle.controller.durableIntentGenerationExtra
import com.poyka.ripdpi.service.lifecycle.controller.explicitUserIntentGenerationExtra
import com.poyka.ripdpi.service.lifecycle.controller.processDeathRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.reserveOwnedStop
import com.poyka.ripdpi.service.lifecycle.controller.transportActivationStartAction
import com.poyka.ripdpi.service.lifecycle.controller.transportFailoverRequestIdExtra
import com.poyka.ripdpi.service.lifecycle.controller.transportFailoverTargetKindExtra
import com.poyka.ripdpi.service.lifecycle.controller.transportFailoverTargetProfileIdExtra
import com.poyka.ripdpi.service.lifecycle.controller.vpnStartGenerationExtra
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import java.util.Optional

internal val Mode.serviceClass: Class<out Service>
    get() =
        when (this) {
            Mode.VPN -> RipDpiVpnService::class.java
            Mode.Proxy -> RipDpiProxyService::class.java
        }

internal class PreparedServiceUserCommands(
    private val dispatch: ServiceControllerDispatch,
    private val profileRecovery: com.poyka.ripdpi.data.ProfileMutationRecoveryAccess,
    private val pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
    private val serviceIntentArbiter: ServiceIntentArbiter,
    private val runtimeResumeIntentTracker: RuntimeResumeIntentTracker,
) : ServiceUserCommands {
    override suspend fun prepareStart(mode: Mode): com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            profileRecovery.readRecovered { pauseAuthority.reserveStart(mode) }
        }

    override suspend fun prepareStop(): com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            profileRecovery.readRecovered { pauseAuthority.reserveStop() }
        }

    override suspend fun prepareStopIfCurrent(
        expected: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ): com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            profileRecovery.readRecovered { pauseAuthority.reserveStopIfCurrent(expected) }
        }

    override suspend fun start(mode: Mode): ServiceStartResult = startPrepared(mode, prepareStart(mode))

    override fun startProfileActivation(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt,
    ): ServiceStartResult {
        val bound =
            pauseAuthority.bindProfileActivation(receipt, mode)
                ?: return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        return startPrepared(mode, bound)
    }

    override fun startPrepared(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
    ): ServiceStartResult {
        val lease =
            if (receipt.mode == mode) serviceIntentArbiter.dispatchExplicit(receipt) else null
        if (lease == null) return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        val result = dispatch.start(mode, startAction, dispatchLease = lease)
        if (result is ServiceStartResult.Accepted) {
            serviceIntentArbiter.runIfExplicitUserIntentCurrent(lease.processGeneration) {
                if (serviceIntentArbiter.isCurrent(lease)) runtimeResumeIntentTracker.recordAcceptedStart()
            }
        }
        return result
    }

    override fun stopPrepared(receipt: com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt): Boolean =
        stopPrepared(receipt, dispatch.statusMode)

    private fun stopPrepared(
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt,
        mode: Mode,
    ): Boolean {
        val lease = serviceIntentArbiter.dispatchExplicit(receipt) ?: return false
        val snapshot = pauseAuthority.snapshotAuthority()
        return if (snapshot.command?.commandId != receipt.commandId || snapshot.reference != receipt.authority) {
            false
        } else {
            dispatch.stop(stopAction, lease, receipt.authority, snapshot, mode)
            true
        }
    }

    override fun finishOwnedRuntime(receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt): Boolean {
        val stopped = pauseAuthority.reserveOwnedStop(receipt) ?: return false
        return stopPrepared(stopped, receipt.mode)
    }

    override suspend fun stop() {
        stopPrepared(prepareStop())
    }
}

internal class ServiceControllerDispatch(
    private val context: Context,
    private val serviceStateStore: ServiceStateStore,
    private val serviceAutomationController: Optional<ServiceAutomationController>,
    private val foregroundServiceStarter: ForegroundServiceStarter,
    private val bootSessionStateStore: BootSessionStateStore,
    private val runtimeResumeIntentTracker: RuntimeResumeIntentTracker,
    private val serviceIntentArbiter: ServiceIntentArbiter,
    private val pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
) {
    val statusMode: Mode get() = serviceStateStore.status.value.second

    private fun acceptedDispatch(
        mode: Mode,
        lease: ServiceDispatchLease?,
    ): ServiceStartResult =
        (lease?.durable as? com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt)?.let(
            ServiceStartResult::Accepted,
        )
            ?: ServiceStartResult.MaintenanceAccepted(mode)

    @Suppress("ReturnCount")
    fun start(
        mode: Mode,
        action: String,
        transportFailoverRequestId: Long? = null,
        transportFailoverTarget: TransportFailoverTarget? = null,
        dispatchLease: ServiceDispatchLease? = null,
        expectedDurableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef? = null,
    ): ServiceStartResult {
        if (expectedDurableReference != null &&
            !serviceIntentArbiter.isDurableCurrent(expectedDurableReference)
        ) {
            return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        }
        if (serviceAutomationController.map { it.interceptStart(mode) }.orElse(false)) {
            return acceptedDispatch(mode, dispatchLease)
        }
        return if (mode == Mode.VPN) {
            serviceIntentArbiter.dispatchVpnStart {
                dispatchStartInternal(
                    mode,
                    action,
                    transportFailoverRequestId,
                    transportFailoverTarget,
                    dispatchLease,
                    expectedDurableReference,
                )
            }
        } else {
            dispatchStartInternal(
                mode,
                action,
                transportFailoverRequestId,
                transportFailoverTarget,
                dispatchLease,
                expectedDurableReference,
            )
        }
    }

    @Suppress("ReturnCount")
    private fun dispatchStartInternal(
        mode: Mode,
        action: String,
        transportFailoverRequestId: Long? = null,
        transportFailoverTarget: TransportFailoverTarget? = null,
        dispatchLease: ServiceDispatchLease? = null,
        expectedDurableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef? = null,
    ): ServiceStartResult {
        if (dispatchLease != null && !serviceIntentArbiter.isCurrent(dispatchLease)) {
            return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        }
        if (mode == Mode.VPN && VpnService.prepare(context) != null) {
            Logger.i(tag = LogTags.SERVICE) {
                "Cannot start VPN service: VPN consent not given"
            }
            return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.VpnConsentMissing)
        }
        when (mode) {
            Mode.VPN -> {
                Logger.i(tag = LogTags.SERVICE) { "Starting VPN" }
                val intent =
                    Intent(context, mode.serviceClass).apply {
                        this.action = action
                        stampExplicitIntent(action, dispatchLease)
                        expectedDurableReference?.let { putExtra(durableIntentGenerationExtra, it.generation) }
                        putExtra(vpnStartGenerationExtra, serviceIntentArbiter.captureVpnStartGeneration())
                        transportFailoverRequestId?.let { requestId ->
                            putExtra(transportFailoverRequestIdExtra, requestId)
                        }
                        transportFailoverTarget?.let { target ->
                            putExtra(transportFailoverTargetKindExtra, target.transportKind)
                            putExtra(transportFailoverTargetProfileIdExtra, target.profileId)
                        }
                    }
                try {
                    foregroundServiceStarter.startForegroundService(context, intent)
                } catch (e: IllegalStateException) {
                    // ForegroundServiceStartNotAllowedException extends IllegalStateException on API 31+
                    Logger.w(e, tag = LogTags.SERVICE) { "Foreground service start blocked" }
                    return ServiceStartResult.Rejected(
                        mode = mode,
                        reason = ServiceStartRejectionReason.ForegroundServiceBlocked(e.message),
                    )
                }
            }

            Mode.Proxy -> {
                Logger.i(tag = LogTags.SERVICE) { "Starting proxy" }
                val intent =
                    Intent(context, mode.serviceClass).apply {
                        this.action = action
                        stampExplicitIntent(action, dispatchLease)
                        expectedDurableReference?.let { putExtra(durableIntentGenerationExtra, it.generation) }
                    }
                try {
                    foregroundServiceStarter.startForegroundService(context, intent)
                } catch (e: IllegalStateException) {
                    // ForegroundServiceStartNotAllowedException extends IllegalStateException on API 31+
                    Logger.w(e, tag = LogTags.SERVICE) { "Foreground service start blocked" }
                    return ServiceStartResult.Rejected(
                        mode = mode,
                        reason = ServiceStartRejectionReason.ForegroundServiceBlocked(e.message),
                    )
                }
            }
        }
        return acceptedDispatch(mode, dispatchLease)
    }

    private fun Intent.stampExplicitIntent(
        action: String,
        lease: ServiceDispatchLease?,
    ) {
        (lease?.durable as? com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt)?.let(::stampRuntimeActivation)
        if (lease != null) {
            putExtra(explicitUserIntentGenerationExtra, lease.processGeneration)
            putExtra(durableIntentGenerationExtra, lease.durable.authority.generation)
        } else if (action == startAction || action == transportActivationStartAction || action == stopAction) {
            error("Prepared command lease is required")
        }
    }

    fun stop(
        action: String,
        lease: ServiceDispatchLease?,
        reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
        expectedSnapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
        mode: Mode = statusMode,
    ) {
        if (!serviceIntentArbiter.isDurableCurrent(reference) ||
            (lease != null && !serviceIntentArbiter.isCurrent(lease))
        ) {
            return
        }
        if (serviceAutomationController.map { it.interceptStop(mode) }.orElse(false)) {
            if (action == stopAction) {
                // Automation consumed the user Stop, so no service callback will
                // record acceptance. Commit the same durable intent here.
                bootSessionStateStore.setWasRunningAtUpdate(false)
                runtimeResumeIntentTracker.recordAcceptedStop()
            }
            return
        }
        Logger.i(tag = LogTags.SERVICE) { if (mode == Mode.VPN) "Stopping VPN" else "Stopping proxy" }
        val intent =
            Intent(context, mode.serviceClass).apply {
                this.action = action
                stampRuntimeStop(expectedSnapshot)
                stampExplicitIntent(action, lease)
                putExtra(durableIntentGenerationExtra, reference.generation)
                putExtra(
                    explicitUserIntentGenerationExtra,
                    lease?.processGeneration ?: serviceIntentArbiter.captureExplicitUserIntentGeneration(),
                )
            }
        try {
            foregroundServiceStarter.startForegroundService(context, intent)
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException extends IllegalStateException on API 31+
            Logger.w(e, tag = LogTags.SERVICE) { "Foreground service start blocked" }
        }
    }
}

internal fun createStickyRecoveryCommand(
    service: Service,
    authority: PauseIntentAuthority,
    arbiter: ServiceIntentArbiter,
    mode: Mode,
    alwaysOn: Boolean = false,
): Intent? {
    val expected = authority.snapshotAuthority()
    val recovery = authority.authorizeRecovery(mode, expected)
    val policyStart = if (alwaysOn && recovery == null) authority.authorizeBootPolicyStart(mode, expected) else null
    val receipt = recovery ?: policyStart ?: return null
    return arbiter.dispatchExplicit(receipt)?.let { lease ->
        Intent(service, service.javaClass).apply {
            action = if (recovery != null) processDeathRecoveryStartAction else android.net.VpnService.SERVICE_INTERFACE
            stampRuntimeActivation(receipt)
            putExtra(durableIntentGenerationExtra, receipt.authority.generation)
            putExtra(explicitUserIntentGenerationExtra, lease.processGeneration)
        }
    }
}
