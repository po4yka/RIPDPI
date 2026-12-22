package com.poyka.ripdpi.service.provider.warp

import com.poyka.ripdpi.core.ResolvedRipDpiWarpConfig
import com.poyka.ripdpi.core.ResolvedRipDpiWarpEndpoint
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException

/** A committed automatic transform, scoped to this one resolved start and immutable profile. */
internal class RuntimeWarpProvisioningPatch(
    val profileId: String,
    val before: WarpCredentials,
    val after: WarpCredentials,
) {
    override fun toString(): String = "RuntimeWarpProvisioningPatch([REDACTED])"
}

internal class ResolvedWarpRuntimeStart(
    val configuration: ResolvedRipDpiWarpConfig,
    val requestedPatch: RuntimeWarpProvisioningPatch?,
) {
    override fun toString(): String = "ResolvedWarpRuntimeStart([REDACTED])"
}

internal class RequestedWarpRuntimeReference(
    val profileId: String,
    val revision: Long,
) {
    override fun toString(): String = "RequestedWarpRuntimeReference([REDACTED])"
}

internal class WarpRuntimeInputs(
    val profile: WarpProfile,
    val credentials: WarpCredentials,
    val endpoint: WarpEndpointCacheEntry?,
)

internal fun resolveConsumedWarp(
    config: RipDpiWarpConfig,
    profileId: String,
    credentials: WarpCredentials,
    endpoint: ResolvedRipDpiWarpEndpoint,
): ResolvedRipDpiWarpConfig {
    val privateKey = requiredWarpKey(credentials.privateKey, "WARP private key missing")
    val publicKey = requiredWarpKey(credentials.publicKey, "WARP public key missing")
    val peerPublicKey = requiredWarpKey(credentials.peerPublicKey, "WARP peer public key missing")
    return ResolvedRipDpiWarpConfig(
        enabled = config.enabled,
        profileId = profileId,
        accountKind = credentials.accountKind,
        deviceId = credentials.deviceId,
        accessToken = credentials.accessToken,
        clientId = credentials.clientId,
        privateKey = privateKey,
        publicKey = publicKey,
        peerPublicKey = peerPublicKey,
        interfaceAddressV4 = credentials.interfaceAddressV4,
        interfaceAddressV6 = credentials.interfaceAddressV6,
        endpoint = endpoint,
        routeMode = config.routeMode,
        routeHosts = config.routeHosts,
        builtInRulesEnabled = config.builtInRulesEnabled,
        endpointSelectionMode = config.endpointSelectionMode,
        manualEndpoint = config.manualEndpoint,
        scannerEnabled = config.scannerEnabled,
        scannerParallelism = config.scannerParallelism,
        scannerMaxRttMs = config.scannerMaxRttMs,
        amnezia = config.amnezia,
        localSocksHost = config.localSocksHost,
        localSocksPort = config.localSocksPort,
        localSocksAuth = config.localSocksAuth,
    )
}

internal fun requiredWarpKey(
    value: String?,
    message: String,
): String =
    value?.takeIf(String::isNotBlank)
        ?: throw ServiceStartupRejectedException(FailureReason.WarpProvisioningFailed(message))
