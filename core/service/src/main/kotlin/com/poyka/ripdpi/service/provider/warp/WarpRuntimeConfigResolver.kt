package com.poyka.ripdpi.service.provider.warp

import com.poyka.ripdpi.core.ResolvedRipDpiWarpEndpoint
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.core.RipDpiWarpManualEndpointConfig
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.GlobalWarpEndpointScopeKey
import com.poyka.ripdpi.data.profile.WarpCredentialStore
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpEndpointStore
import com.poyka.ripdpi.data.profile.WarpProfileStore
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.data.warp.WarpAccountKindZeroTrust
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointResolutionOrigin
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointScanContext
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointScanner
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpEnrollmentOrchestrator
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

internal interface WarpRuntimeConfigResolver {
    suspend fun resolve(
        config: RipDpiWarpConfig,
        requestedReference: com.poyka.ripdpi.service.provider.warp.RequestedWarpRuntimeReference?,
        networkScopeKey: String? = null,
        networkMode: RelayRuntimeNetworkMode = RelayRuntimeNetworkMode.Vpn,
    ): ResolvedWarpRuntimeStart
}

@Singleton
internal class DefaultWarpRuntimeConfigResolver
    @Inject
    constructor(
        private val credentialStore: WarpCredentialStore,
        private val endpointStore: WarpEndpointStore,
        private val enrollmentOrchestrator: WarpEnrollmentOrchestrator,
        private val profileMutations: ProfileMutationCoordinator,
        private val profileStore: WarpProfileStore,
        private val endpointScanner: WarpEndpointScanner,
    ) : WarpRuntimeConfigResolver {
        override suspend fun resolve(
            config: RipDpiWarpConfig,
            requestedReference: RequestedWarpRuntimeReference?,
            networkScopeKey: String?,
            networkMode: RelayRuntimeNetworkMode,
        ): ResolvedWarpRuntimeStart {
            require(config.enabled) { "WARP runtime requested while disabled" }
            val reference = checkNotNull(requestedReference) { "WARP requires a frozen profile reference" }
            val profileId = reference.profileId.ifBlank { error("No WARP profile configured for this start") }
            val scopeKey = networkScopeKey?.takeIf(String::isNotBlank) ?: GlobalWarpEndpointScopeKey
            val captured = loadRuntimeInputs(profileId, reference.revision, scopeKey)
            val initialCredentials = captured.credentials
            // The provider cannot restore a lost local key pair through GET /reg/{id}.
            requiredWarpKey(initialCredentials.privateKey, "WARP private key missing")
            requiredWarpKey(initialCredentials.publicKey, "WARP public key missing")
            val context = WarpEndpointScanContext.forRuntime(initialCredentials, config, networkMode)
            val needsRefresh =
                initialCredentials.peerPublicKey.isNullOrBlank() ||
                    initialCredentials.interfaceAddressV4.isNullOrBlank()
            val provisioning =
                if (needsRefresh) {
                    check(initialCredentials.accountKind != WarpAccountKindZeroTrust) {
                        "Zero Trust profiles require a complete local import"
                    }
                    enrollmentOrchestrator
                        .refreshProvisioning(profileId, initialCredentials, reference.revision, scopeKey, context)
                } else {
                    null
                }
            val credentials = provisioning?.credentials ?: initialCredentials
            val endpoint =
                if (config.endpointSelectionMode == "manual") {
                    config.manualEndpoint.toResolvedEndpoint()
                } else {
                    val selected =
                        provisioning?.endpoint ?: if (provisioning == null) {
                            selectRuntimeEndpoint(captured.profile, reference, context, scopeKey, captured.endpoint)
                        } else {
                            null
                        }
                    selected?.toResolvedEndpoint() ?: throw ServiceStartupRejectedException(
                        FailureReason.WarpEndpointUnavailable("No authenticated WARP endpoint is available"),
                    )
                }
            if (provisioning == null) {
                profileMutations.readRecovered {
                    check(
                        profileMutations.warpRuntimeRevision(profileId) == reference.revision &&
                            credentialStore.load(profileId) == credentials,
                    ) { "Runtime WARP credentials changed during resolution" }
                }
            }
            val resolved = resolveConsumedWarp(config, profileId, credentials, endpoint)
            val patch =
                provisioning?.let {
                    RuntimeWarpProvisioningPatch(profileId, initialCredentials, checkNotNull(it.credentials))
                }
            return ResolvedWarpRuntimeStart(resolved, patch)
        }

        private suspend fun loadRuntimeInputs(
            profileId: String,
            expectedRevision: Long,
            scopeKey: String,
        ): WarpRuntimeInputs =
            profileMutations.readRecovered {
                check(profileMutations.warpRuntimeRevision(profileId) == expectedRevision) {
                    "Runtime WARP profile changed before resolution"
                }
                val credentials =
                    checkNotNull(credentialStore.load(profileId)) { "WARP credentials are unavailable" }
                val profile = checkNotNull(profileStore.load(profileId)) { "WARP profile is unavailable" }
                WarpRuntimeInputs(
                    profile,
                    credentials,
                    endpointStore.load(profileId, scopeKey)
                        ?: endpointStore.load(profileId, GlobalWarpEndpointScopeKey),
                )
            }

        private suspend fun selectRuntimeEndpoint(
            profile: com.poyka.ripdpi.data.profile.WarpProfile,
            reference: RequestedWarpRuntimeReference,
            context: WarpEndpointScanContext,
            scopeKey: String,
            provisioned: WarpEndpointCacheEntry?,
        ): WarpEndpointCacheEntry? {
            val selected =
                endpointScanner.resolveEndpoint(
                    profile.id,
                    scopeKey,
                    provisioned,
                    WarpEndpointResolutionOrigin.RuntimeProvisioning,
                    context,
                ) ?: return null
            check(
                profileMutations.upsertWarpForRuntimeProvisioning(
                    profile,
                    context.credentials,
                    endpointStore.loadAll(profile.id).filter { it.networkScopeKey != scopeKey } + selected,
                    false,
                    context.scannerMode,
                    context.credentials,
                    reference.revision,
                ),
            ) { "Runtime WARP endpoint selection was superseded by a user mutation" }
            return selected
        }

        private fun WarpEndpointCacheEntry.toResolvedEndpoint(): ResolvedRipDpiWarpEndpoint =
            ResolvedRipDpiWarpEndpoint(
                host = host.orEmpty(),
                ipv4 = ipv4,
                ipv6 = ipv6,
                port = port,
                source = source,
            )

        private fun RipDpiWarpManualEndpointConfig.toResolvedEndpoint(): ResolvedRipDpiWarpEndpoint {
            val normalizedHost = host.ifBlank { ipv4.ifBlank { ipv6 } }
            require(normalizedHost.isNotBlank()) { "Manual WARP endpoint host is blank" }
            return ResolvedRipDpiWarpEndpoint(
                host = normalizedHost,
                ipv4 = ipv4.takeIf(String::isNotBlank),
                ipv6 = ipv6.takeIf(String::isNotBlank),
                port = port,
                source = "manual",
            )
        }
    }

@Module
@InstallIn(SingletonComponent::class)
internal abstract class WarpRuntimeConfigResolverModule {
    @Binds
    @Singleton
    abstract fun bindWarpRuntimeConfigResolver(resolver: DefaultWarpRuntimeConfigResolver): WarpRuntimeConfigResolver
}
