package com.poyka.ripdpi.service.provider.warp.enrollment

import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.data.warp.DefaultWarpProfileId

data class WarpEnrollmentSnapshot(
    val profile: WarpProfile,
    val credentials: WarpCredentials? = null,
    val endpoint: WarpEndpointCacheEntry? = null,
)

data class WarpZeroTrustImportRequest(
    val profileId: String = DefaultWarpProfileId,
    val displayName: String,
    val organization: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String? = null,
    val clientId: String? = null,
    val privateKey: String? = null,
    val publicKey: String? = null,
    val peerPublicKey: String? = null,
    val interfaceAddressV4: String? = null,
    val interfaceAddressV6: String? = null,
    val endpoint: WarpEndpointCacheEntry? = null,
)

internal fun ProfileMutationOutcome.requireAppliedWarpMutation() {
    check(this != ProfileMutationOutcome.Superseded) { "WARP profile mutation was superseded" }
}
