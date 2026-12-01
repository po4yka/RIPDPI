package com.poyka.ripdpi.service.provider.warp.enrollment

import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.WarpCredentialStore
import com.poyka.ripdpi.data.profile.WarpEndpointStore
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.WarpProfileStore
import com.poyka.ripdpi.data.warp.WarpSetupStateNeedsAttention
import com.poyka.ripdpi.service.provider.warp.endpoint.lastScannerModeOrAutomatic
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

interface WarpProfileActivationService {
    suspend fun activateProfile(
        profile: WarpProfile,
        scannerMode: String,
    )

    suspend fun markProfileNeedsAttention(profile: WarpProfile)

    suspend fun clearActiveProfile(profileId: String)
}

@Singleton
class DefaultWarpProfileActivationService
    @Inject
    constructor(
        private val profileStore: WarpProfileStore,
        private val credentialStore: WarpCredentialStore,
        private val endpointStore: WarpEndpointStore,
        private val profileMutations: ProfileMutationCoordinator,
        private val mutationLock: WarpStoreMutationLock,
    ) : WarpProfileActivationService {
        override suspend fun activateProfile(
            profile: WarpProfile,
            scannerMode: String,
        ) {
            persistProfile(
                com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                profile,
                scannerMode,
                activate = true,
            )
        }

        override suspend fun markProfileNeedsAttention(profile: WarpProfile) =
            mutationLock.mutex.withLock {
                profileMutations.recover()
                val previousProfile = profileStore.load(profile.id) ?: return@withLock
                val updatedProfile = previousProfile.copy(setupState = WarpSetupStateNeedsAttention)
                persistProfile(
                    origin = com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.InternalReconcile,
                    profile = updatedProfile,
                    scannerMode = updatedProfile.lastScannerModeOrAutomatic(),
                    activate = profileStore.activeProfileId() == profile.id,
                )
            }

        override suspend fun clearActiveProfile(profileId: String) {
            profileMutations.deactivateWarp(
                profileMutations.captureMutation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitDeletion,
                ),
                profileId,
            )
        }

        private suspend fun persistProfile(
            origin: com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin,
            profile: WarpProfile,
            scannerMode: String,
            activate: Boolean,
        ) {
            val preparation = profileMutations.captureMutation(origin)
            profileMutations.recover()
            val credentials = credentialStore.load(profile.id) ?: error("No WARP credentials found for ${profile.id}")
            profileMutations.upsertWarp(
                preparation,
                profile = profile,
                credentials = credentials,
                endpoints = endpointStore.loadAll(profile.id),
                activate = activate,
                scannerMode = scannerMode,
            )
        }
    }
