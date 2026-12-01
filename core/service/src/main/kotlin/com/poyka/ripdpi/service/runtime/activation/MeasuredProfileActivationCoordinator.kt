package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.mutation.ProfileMutationRecoveryCoordinator
import com.poyka.ripdpi.data.mutation.ProfileUtilitySelectionResult
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartPreflightResult
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.policy.applied.MeasuredActivationRegistry
import com.poyka.ripdpi.service.runtime.coordinator.FailedSwitchRestorer
import com.poyka.ripdpi.service.runtime.session.RuntimePolicyReloadIntent
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.session.config.MeasuredProfileSelectionLease
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MeasuredProfileActivationCoordinator
    @Inject
    constructor(
        private val mutations: ProfileMutationRecoveryCoordinator,
        private val settings: AppSettingsRepository,
        private val authority: PauseIntentAuthority,
        private val controller: ServiceController,
        private val measured: MeasuredActivationRegistry,
        private val runtimes: ServiceRuntimeRegistry,
        private val failedSwitchRestorer: FailedSwitchRestorer,
    ) {
        suspend fun select(lease: MeasuredProfileSelectionLease): MeasuredProfileActivationFailure? {
            val mode =
                if (lease.reference is ProfileUtilityReference.Xray) {
                    Mode.VPN
                } else {
                    Mode.fromString(settings.snapshot().ripdpiMode)
                }
            return if (controller.preflight(mode) is ServiceStartPreflightResult.Rejected) {
                MeasuredProfileActivationFailure.SelectionFailed
            } else {
                when (val selected = mutations.selectMeasuredProfile(lease, mode)) {
                    is ProfileUtilitySelectionResult.Selected -> activateSelected(selected, lease, mode)
                    else -> MeasuredProfileActivationFailure.EnvironmentChanged
                }
            }
        }

        private suspend fun activateSelected(
            selected: ProfileUtilitySelectionResult.Selected,
            lease: MeasuredProfileSelectionLease,
            mode: Mode,
        ): MeasuredProfileActivationFailure? {
            var bound: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt? = null
            val origin = failedSwitchRestorer.captureRunning()
            val outcome =
                runCatching {
                    measured.register(selected.receipt, lease, selected.catalogGeneration)
                    bound = measured.bind(selected.receipt, mode)
                    val captured = bound
                    if (captured == null) {
                        MeasuredProfileActivationFailure.EnvironmentChanged
                    } else {
                        dispatchBound(captured, lease, mode)
                    }
                }
            if (outcome.isFailure || outcome.getOrNull() != null) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    // The stored rows go back to the previous selection; a failed reload stopped it, so restart it.
                    val cleanupFailure =
                        runCatching {
                            cancelOwned(selected.receipt, bound)
                            if (mutations.revertRejectedSwitch(selected.receipt) && origin != null) {
                                failedSwitchRestorer.restore(origin)
                            }
                        }.exceptionOrNull()
                    if (cleanupFailure != null) {
                        val original = outcome.exceptionOrNull()
                        if (original != null) original.addSuppressed(cleanupFailure) else throw cleanupFailure
                    }
                }
            }
            return outcome.getOrThrow()
        }

        private suspend fun dispatchBound(
            bound: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
            lease: MeasuredProfileSelectionLease,
            mode: Mode,
        ): MeasuredProfileActivationFailure? {
            val runtime = runtimes.current(mode)
            val accepted =
                if (runtime != null) {
                    runtime.reloadConnectionPolicy(RuntimePolicyReloadIntent.Explicit(bound)) {
                        authority.isCurrent(bound) && lease.externalEnvironmentMatchesNow()
                    }
                } else {
                    controller.startPrepared(mode, bound) is ServiceStartResult.Accepted
                }
            return if (accepted) null else MeasuredProfileActivationFailure.SelectionFailed
        }

        private fun cancelOwned(
            selected: com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt,
            bound: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
        ) {
            try {
                if (bound == null) {
                    authority.cancelProfileActivation(selected)
                } else {
                    authority.cancelPendingActivation(bound)
                }
            } finally {
                measured.release(selected.commandId)
            }
        }
    }

enum class MeasuredProfileActivationFailure { EnvironmentChanged, SelectionFailed }
