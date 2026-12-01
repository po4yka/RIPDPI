package com.poyka.ripdpi.service.lifecycle.boot

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.runtime.BootSessionPointer
import com.poyka.ripdpi.data.runtime.BootSessionStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reconciles a durable running-session intent when Android recreates the app UI
 * without re-delivering the VPN service's `START_STICKY` intent.
 *
 * The activity-visible caller supplies foreground-service start eligibility. A
 * sticky service restart remains the primary recovery path; a non-halted
 * process-local state therefore makes this fallback a no-op.
 */
@Singleton
class ProcessDeathResumeCoordinator
    @Inject
    constructor(
        private val bootSessionStateStore: BootSessionStateStore,
        private val profileGuard: BootResumeProfileGuard,
        private val serviceController: ServiceController,
        private val serviceStateStore: ServiceStateStore,
        private val serviceIntentArbiter: ServiceIntentArbiter,
    ) {
        private val resumeMutex = Mutex()
        private var completed = false
        private val log = Logger.withTag("ProcessDeathResume")

        suspend fun resumeIfNeeded() {
            resumeMutex.withLock {
                if (!completed) reconcile()
            }
        }

        private suspend fun reconcile() {
            val reference = serviceController.captureRuntimeSnapshot()
            val pointer = bootSessionStateStore.lastSession()
            if (pointer == null || !isCurrent(pointer)) {
                completed = true
            } else {
                val resumable = profileGuard.isResumable(pointer.profileId)
                arbitrateResume(pointer, resumable, reference)
            }
        }

        private fun arbitrateResume(
            pointer: BootSessionPointer,
            resumable: Boolean,
            reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
        ) {
            val recovered =
                serviceIntentArbiter.recovery {
                    when {
                        !isCurrent(pointer) -> {
                            completed = true
                            log.i { "Skipping superseded process-death resume" }
                            false
                        }

                        !resumable -> {
                            completed = true
                            bootSessionStateStore.clear()
                            log.w { "Skipping process-death resume because the recorded profile is stale" }
                            false
                        }

                        else -> {
                            start(pointer, reference)
                            true
                        }
                    }
                }
            if (recovered == null) {
                completed = true
                log.i { "Skipping process-death resume superseded by explicit user intent" }
            }
        }

        private fun start(
            pointer: BootSessionPointer,
            reference: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
        ) {
            val result = serviceController.startForProcessDeathRecovery(pointer.mode, reference)
            if (result is ServiceStartResult.Accepted) {
                completed = true
            }
            reconnectingResumeMode(result, serviceStateStore.status.value.first)
                ?.let { mode -> serviceStateStore.setStatus(AppStatus.Reconnecting, mode) }
            log.i { "process-death resume: starting ${pointer.mode} -> $result" }
        }

        private fun isCurrent(pointer: BootSessionPointer): Boolean =
            serviceStateStore.status.value.first == AppStatus.Halted &&
                bootSessionStateStore.wasRunningAtUpdate() &&
                bootSessionStateStore.lastSession() == pointer
    }
