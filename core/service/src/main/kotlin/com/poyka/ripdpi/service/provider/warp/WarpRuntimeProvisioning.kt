package com.poyka.ripdpi.service.provider.warp

import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointScanContext
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpProvisioningException
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpEnrollmentOrchestrator
import kotlinx.coroutines.CancellationException

internal suspend fun WarpEnrollmentOrchestrator.refreshProvisioning(
    profileId: String,
    before: com.poyka.ripdpi.data.profile.WarpCredentials,
    expectedRevision: Long,
    networkScopeKey: String,
    context: WarpEndpointScanContext,
): com.poyka.ripdpi.service.provider.warp.enrollment.WarpEnrollmentSnapshot =
    try {
        refreshProfileForRuntime(
            profileId,
            before,
            expectedRevision,
            networkScopeKey,
            context,
        )
    } catch (error: CancellationException) {
        throw error
    } catch (
        @Suppress("TooGenericExceptionCaught") error: Exception,
    ) {
        throw error.toStartupRejectedException()
    }

private fun Exception.toStartupRejectedException(): ServiceStartupRejectedException {
    val message =
        when (this) {
            is WarpProvisioningException.AuthFailure -> {
                message ?: "WARP provisioning authentication failed"
            }

            is WarpProvisioningException.MalformedResponse -> {
                message ?: "WARP provisioning returned malformed data"
            }

            else -> {
                message ?: "WARP provisioning refresh failed"
            }
        }
    return ServiceStartupRejectedException(
        FailureReason.WarpProvisioningFailed(message),
    ).also { rejected ->
        rejected.initCause(this)
    }
}
