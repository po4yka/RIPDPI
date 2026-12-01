package com.poyka.ripdpi.service.policy.requested

import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proto.AppSettings
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Mandatory canonical post-image capture, performed before the short claim/ACK locks. */
internal fun interface RequestedRuntimeConfigurationSource {
    suspend fun capture(
        mode: Mode,
        settings: AppSettings,
        awg: AwgActivationRequest?,
    ): RequestedRuntimeConfiguration
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class RequestedRuntimeConfigurationSourceModule {
    @Binds
    @Singleton
    abstract fun source(capture: RequestedRuntimeConfigurationCapture): RequestedRuntimeConfigurationSource
}
