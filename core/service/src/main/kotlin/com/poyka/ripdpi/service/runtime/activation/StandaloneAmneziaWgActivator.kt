package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.data.ProfileMutationCoordinator
import com.poyka.ripdpi.data.awg.AwgProfileRepository
import com.poyka.ripdpi.data.profile.ProfileSelectionStore
import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import com.poyka.ripdpi.data.profile.wireguard.requireRuntimeReady
import com.poyka.ripdpi.data.profile.xray.VpnProviderKind
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.lifecycle.controller.VpnTransportActivationController
import com.poyka.ripdpi.service.provider.awg.AwgEgressSelectionSource
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyOutcome
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.relay.model.TransportKindAmneziaWg
import com.poyka.ripdpi.service.relay.model.transportApplyWaitMillis
import com.poyka.ripdpi.service.runtime.coordinator.FailedSwitchRestorer
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The `:app`-callable entry point for activating a standalone AmneziaWG profile. */
interface StandaloneAmneziaWgActivator {
    /**
     * Selects [request] as the VPN-mode AmneziaWG egress and starts the VPN service.
     * Throws [IllegalStateException] when Android rejects the service start.
     */
    suspend fun activate(request: AwgActivationRequest)

    /** Clears the selected standalone AWG egress and stops the owned VPN session. */
    suspend fun deactivate()

    /**
     * [deactivate] for a choice the user makes now. A later start or reconnect keeps AWG selected,
     * so this does not require that the selection is the latest service intent.
     */
    suspend fun deactivateCurrentSelection() = deactivate()
}

@Singleton
internal class DefaultStandaloneAmneziaWgActivator
    private constructor(
        private val serviceController: ServiceController,
        private val profileSelections: ProfileSelectionStore,
        private val profileLoader: AwgProfileLoader,
        private val activationController: VpnTransportActivationController,
        private val applyTracker: TransportFailoverApplyTracker,
        private val serviceIntentArbiter: ServiceIntentArbiter,
        private val pauseAuthority: PauseIntentAuthority,
        private val profileMutations: ProfileMutationCoordinator,
        private val failedSwitchRestorer: FailedSwitchRestorer,
    ) : StandaloneAmneziaWgActivator,
        AwgEgressSelectionSource {
        @Inject
        constructor(
            serviceController: ServiceController,
            profileSelections: ProfileSelectionStore,
            profileRepository: AwgProfileRepository,
            activationController: VpnTransportActivationController,
            applyTracker: TransportFailoverApplyTracker,
            serviceIntentArbiter: ServiceIntentArbiter,
            pauseAuthority: PauseIntentAuthority,
            profileMutations: ProfileMutationCoordinator,
            failedSwitchRestorer: FailedSwitchRestorer,
        ) : this(
            serviceController = serviceController,
            profileSelections = profileSelections,
            profileLoader = AwgProfileLoader { profileId -> profileRepository.load(profileId)?.request },
            activationController = activationController,
            applyTracker = applyTracker,
            serviceIntentArbiter = serviceIntentArbiter,
            pauseAuthority = pauseAuthority,
            profileMutations = profileMutations,
            failedSwitchRestorer = failedSwitchRestorer,
        )

        internal constructor(
            serviceController: ServiceController,
            profileSelections: ProfileSelectionStore,
            loadProfile: suspend (String) -> AwgActivationRequest?,
            activationController: VpnTransportActivationController,
            applyTracker: TransportFailoverApplyTracker,
            serviceIntentArbiter: ServiceIntentArbiter,
            pauseAuthority: PauseIntentAuthority,
            profileMutations: ProfileMutationCoordinator,
            failedSwitchRestorer: FailedSwitchRestorer,
        ) : this(
            serviceController,
            profileSelections,
            AwgProfileLoader(loadProfile),
            activationController,
            applyTracker,
            serviceIntentArbiter,
            pauseAuthority,
            profileMutations,
            failedSwitchRestorer,
        )

        // Explicit standalone selection wins until a normal/simple start clears its pointer.
        override val selectionPriority: Int = -10

        private val lifecycleLock = Mutex()
        private val selectionLock = Mutex()
        private var selectedRequest: AwgActivationRequest? = null
        private var selectedGeneration: Long? = null

        @Suppress("TooGenericExceptionCaught")
        override suspend fun activate(request: AwgActivationRequest) {
            request.requireRuntimeReady()
            val preparation = profileMutations.captureMutation(ProfileMutationOrigin.ExplicitActivation)
            val origin = failedSwitchRestorer.captureRunning()
            lifecycleLock.withLock {
                val requestId = applyTracker.begin()
                var activationReceipt: ProfileActivationReceipt? = null
                try {
                    withContext(NonCancellable) {
                        val outcome = profileMutations.activateStandaloneAwg(preparation, request.profileId)
                        val reserved =
                            outcome as? ProfileMutationOutcome.Reserved
                                ?: error("AmneziaWG activation was superseded")
                        activationReceipt =
                            reserved.receipt as? ProfileActivationReceipt
                                ?: error("AmneziaWG activation requires a profile activation receipt")
                    }
                    currentCoroutineContext().ensureActive()
                    val receipt = checkNotNull(activationReceipt)
                    val bound =
                        pauseAuthority.bindProfileActivation(receipt, Mode.VPN)
                            ?: error("AmneziaWG activation was superseded")
                    selectionLock.withLock { publishActivation(request, requestId, bound) }
                    when (applyTracker.awaitOutcome(requestId, transportApplyWaitMillis(TransportKindAmneziaWg))) {
                        TransportFailoverApplyOutcome.Applied -> {
                            Unit
                        }

                        TransportFailoverApplyOutcome.RollbackSafeFailure -> {
                            error("AmneziaWG activation failed")
                        }

                        TransportFailoverApplyOutcome.TimedOutInFlight -> {
                            error("AmneziaWG activation is still in flight")
                        }
                    }
                } catch (failure: Exception) {
                    try {
                        withContext(NonCancellable) {
                            val outcome =
                                applyTracker.settleCancellation(
                                    requestId,
                                    transportApplyWaitMillis(TransportKindAmneziaWg),
                                )
                            if (outcome == TransportFailoverApplyOutcome.RollbackSafeFailure) {
                                val switchGeneration = selectionLock.withLock { selectedGeneration }
                                val reverted =
                                    activationReceipt?.let { rollbackSelection(request.profileId, it) } == true
                                if (reverted && origin != null && switchGeneration != null) {
                                    failedSwitchRestorer.restore(origin.copy(intentGeneration = switchGeneration))
                                }
                            }
                        }
                    } catch (cleanupFailure: Exception) {
                        if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
                    }
                    throw failure
                }
            }
        }

        private fun publishActivation(
            request: AwgActivationRequest,
            requestId: Long,
            receipt: RuntimeActivationReceipt,
        ) {
            serviceIntentArbiter.serialize {
                check(pauseAuthority.isCurrent(receipt)) { "AmneziaWG activation was superseded" }
                selectedRequest = request
                selectedGeneration = serviceIntentArbiter.captureExplicitUserIntentGeneration()
                when (
                    val dispatch =
                        activationController.startVpnTransport(
                            requestId,
                            TransportFailoverTarget(TransportKindAmneziaWg, request.profileId),
                            receipt,
                        )
                ) {
                    is ServiceStartResult.Accepted -> {
                        selectedGeneration = serviceIntentArbiter.captureExplicitUserIntentGeneration()
                    }

                    is ServiceStartResult.MaintenanceAccepted -> {
                        error("AmneziaWG activation requires a runtime activation receipt")
                    }

                    is ServiceStartResult.Rejected -> {
                        applyTracker.recordRollbackSafeFailure(requestId)
                        error("AmneziaWG VPN start rejected: ${dispatch.reason}")
                    }
                }
            }
        }

        private suspend fun rollbackSelection(
            profileId: String,
            receipt: ProfileActivationReceipt,
        ): Boolean =
            selectionLock.withLock {
                profileMutations.compensateStandaloneAwg(receipt, profileId).also { compensated ->
                    if (compensated) {
                        selectedRequest = null
                        selectedGeneration = null
                    }
                }
            }

        override suspend fun deactivate() = deactivate(requireLatestIntent = true)

        override suspend fun deactivateCurrentSelection() = deactivate(requireLatestIntent = false)

        private suspend fun deactivate(requireLatestIntent: Boolean) {
            val selection =
                selectionLock.withLock {
                    val authority = pauseAuthority.snapshotAuthority()
                    val persisted = profileSelections.snapshot()
                    serviceIntentArbiter.serialize {
                        if (pauseAuthority.snapshotAuthority() != authority) return@serialize null
                        val currentId = persisted.awgProfileId
                        currentId
                            ?.takeIf {
                                persisted.xray.kind == VpnProviderKind.Native &&
                                    (selectedRequest == null || selectedRequest?.profileId == currentId) &&
                                    (
                                        !requireLatestIntent ||
                                            selectedGeneration == null ||
                                            selectedGeneration ==
                                            serviceIntentArbiter.captureExplicitUserIntentGeneration()
                                    )
                            }?.let { it to pauseAuthority.snapshotAuthority() }
                    }
                } ?: return
            withContext(NonCancellable) {
                val receipt = serviceController.prepareStopIfCurrent(selection.second) ?: return@withContext
                val clearFailure =
                    runCatching {
                        lifecycleLock.withLock {
                            selectionLock.withLock {
                                if (profileMutations.clearStandaloneAwg(receipt, selection.first)) {
                                    selectedRequest = null
                                    selectedGeneration = null
                                }
                            }
                        }
                    }.exceptionOrNull()
                val dispatchFailure = runCatching { serviceController.stopPrepared(receipt) }.exceptionOrNull()
                if (clearFailure != null) {
                    if (dispatchFailure != null && dispatchFailure !== clearFailure) {
                        clearFailure.addSuppressed(dispatchFailure)
                    }
                    throw clearFailure
                }
                if (dispatchFailure != null) throw dispatchFailure
            }
        }

        override suspend fun selectedAwgEgress(): AwgActivationRequest? =
            selectionLock.withLock {
                val selection = profileSelections.snapshot()
                if (selection.xray.kind != VpnProviderKind.Native) return@withLock null
                val profileId = selection.awgProfileId ?: return@withLock null
                selectedRequest?.takeIf { it.profileId == profileId }?.let { return@withLock it }
                profileLoader
                    .load(profileId)
                    ?.also { selectedRequest = it }
                    ?: error("Selected standalone AWG profile is unavailable")
            }
    }

private fun interface AwgProfileLoader {
    suspend fun load(profileId: String): AwgActivationRequest?
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class StandaloneAmneziaWgActivatorModule {
    @Binds
    @Singleton
    abstract fun bindStandaloneAmneziaWgActivator(
        activator: DefaultStandaloneAmneziaWgActivator,
    ): StandaloneAmneziaWgActivator

    @Binds
    @IntoSet
    @Singleton
    abstract fun bindAwgEgressSelectionSource(activator: DefaultStandaloneAmneziaWgActivator): AwgEgressSelectionSource
}
