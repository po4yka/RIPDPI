package com.poyka.ripdpi.backup

import android.util.Log
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsHistoryResetStore
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Resets database state atomically, then clears session history and user-owned files. */
class ResetAllSettingsUseCase
    @Inject
    constructor(
        private val resetEventRecorder: ResetEventRecorder,
        private val profileMutations: ProfileMutationCoordinator,
        private val userSessionResetStore: UserSessionResetStore,
        private val diagnosticsHistoryResetStore: DiagnosticsHistoryResetStore,
        private val userArtifactResetStore: UserArtifactResetStore,
        private val cacheDirectoryCleaner: CacheDirectoryCleaner,
    ) {
        suspend fun reset() =
            withContext(NonCancellable) {
                // Reset can erase the owned stores even if legacy settings cannot be decoded.
                resetEventRecorder.recordResetInitiated()
                profileMutations.runReset {
                    userSessionResetStore.clearAll()
                    diagnosticsHistoryResetStore.clearRuntimeHistory()
                    userArtifactResetStore.clearAll()
                    cacheDirectoryCleaner.clearCaches()
                }
                Log.i("ResetAllSettings", "Reset complete: all user stores wiped; restart pending")
            }
    }
