package com.poyka.ripdpi.service.provider.warp.enrollment

import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.GlobalWarpEndpointScopeKey
import com.poyka.ripdpi.data.profile.WarpCredentialStore
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointStore
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.WarpProfileStore
import com.poyka.ripdpi.data.warp.WarpAccountKindZeroTrust
import com.poyka.ripdpi.data.warp.WarpScannerModeManual
import com.poyka.ripdpi.data.warp.WarpSetupStateProvisioned
import com.poyka.ripdpi.service.provider.warp.endpoint.normalizeWarpProfileId
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

interface WarpCredentialProfileMutationService {
    /** Saves a local license. Existing or imported account-kind metadata needs a server refresh. */
    suspend fun attachWarpPlusLicense(
        profileId: String,
        license: String,
    ): WarpEnrollmentSnapshot

    suspend fun removeWarpPlusLicense(profileId: String): WarpEnrollmentSnapshot

    suspend fun importZeroTrustProfile(request: WarpZeroTrustImportRequest): WarpEnrollmentSnapshot

    suspend fun resetProfile(profileId: String)
}

@Singleton
class DefaultWarpCredentialProfileMutationService
    @Inject
    constructor(
        private val profileStore: WarpProfileStore,
        private val credentialStore: WarpCredentialStore,
        private val endpointStore: WarpEndpointStore,
        private val mutationLock: WarpStoreMutationLock,
        private val profileMutations: ProfileMutationCoordinator,
    ) : WarpCredentialProfileMutationService {
        override suspend fun attachWarpPlusLicense(
            profileId: String,
            license: String,
        ): WarpEnrollmentSnapshot =
            mutateProfile(profileId) { profile, credentials ->
                require(license.isNotBlank()) { "WARP+ license must not be blank" }
                // A local license is metadata; only a server refresh can reconcile account kind.
                profile to credentials.copy(license = license)
            }

        override suspend fun removeWarpPlusLicense(profileId: String): WarpEnrollmentSnapshot =
            mutateProfile(profileId) { profile, credentials ->
                profile to credentials.copy(license = null)
            }

        override suspend fun importZeroTrustProfile(request: WarpZeroTrustImportRequest): WarpEnrollmentSnapshot {
            require(request.displayName.isNotBlank()) { "Zero Trust display name must not be blank" }
            require(request.organization.isNotBlank()) { "Zero Trust organization must not be blank" }
            require(request.deviceId.isNotBlank()) { "Zero Trust device id must not be blank" }
            require(request.accessToken.isNotBlank()) { "Zero Trust access token must not be blank" }
            val profileId = normalizeWarpProfileId(request.profileId, request.displayName)
            val endpoint = request.validatedEndpoint(profileId)
            val profile =
                WarpProfile(
                    id = profileId,
                    accountKind = WarpAccountKindZeroTrust,
                    displayName = request.displayName,
                    zeroTrustOrg = request.organization,
                    setupState = WarpSetupStateProvisioned,
                    lastProvisionedAtEpochMillis = System.currentTimeMillis(),
                )
            val credentials =
                WarpCredentials(
                    profileId = profileId,
                    deviceId = request.deviceId,
                    accessToken = request.accessToken,
                    accountKind = WarpAccountKindZeroTrust,
                    displayName = request.displayName,
                    zeroTrustOrg = request.organization,
                    refreshToken = request.refreshToken,
                    clientId = request.clientId,
                    privateKey = request.privateKey,
                    publicKey = request.publicKey,
                    peerPublicKey = request.peerPublicKey,
                    interfaceAddressV4 = request.interfaceAddressV4,
                    interfaceAddressV6 = request.interfaceAddressV6,
                )
            val preparation =
                profileMutations.captureMutation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                )
            return mutationLock.mutex.withLock {
                profileMutations
                    .upsertWarp(
                        preparation,
                        profile = profile,
                        credentials = credentials,
                        endpoints = listOf(endpoint),
                        activate = true,
                        scannerMode = WarpScannerModeManual,
                    ).requireAppliedWarpMutation()
                WarpEnrollmentSnapshot(profile = profile, credentials = credentials, endpoint = endpoint)
            }
        }

        override suspend fun resetProfile(profileId: String) {
            val preparation =
                profileMutations.captureMutation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitDeletion,
                )
            mutationLock.mutex.withLock {
                profileMutations.recover()
                profileMutations.deleteWarp(
                    preparation,
                    profileId = profileId,
                    clearActive = profileStore.activeProfileId() == profileId,
                )
                Unit
            }
        }

        private suspend fun mutateProfile(
            profileId: String,
            transform: suspend (WarpProfile, WarpCredentials) -> Pair<WarpProfile, WarpCredentials>,
        ): WarpEnrollmentSnapshot =
            mutationLock.mutex.withLock {
                profileMutations.recover()
                val profile = profileStore.load(profileId) ?: error("No WARP profile found for $profileId")
                val credentials = credentialStore.load(profileId) ?: error("No WARP credentials found for $profileId")
                val (updatedProfile, updatedCredentials) = transform(profile, credentials)
                val activate = profileStore.activeProfileId() == profileId
                profileMutations
                    .upsertWarp(
                        profileMutations.captureMutation(
                            com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.SavedEdit,
                        ),
                        profile = updatedProfile,
                        credentials = updatedCredentials,
                        endpoints = endpointStore.loadAll(profileId),
                        activate = activate,
                        scannerMode = WarpScannerModeManual,
                    ).requireAppliedWarpMutation()
                WarpEnrollmentSnapshot(
                    profile = updatedProfile,
                    credentials = updatedCredentials,
                    endpoint = endpointStore.load(profileId, GlobalWarpEndpointScopeKey),
                )
            }
    }
