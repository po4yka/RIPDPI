package com.poyka.ripdpi.service.runtime.bootstrap

import com.poyka.ripdpi.core.RipDpiWarpEndpointProbeBindings
import com.poyka.ripdpi.core.RipDpiWarpNativeBindings
import com.poyka.ripdpi.service.provider.warp.endpoint.DefaultWarpEndpointProbe
import com.poyka.ripdpi.service.provider.warp.endpoint.DefaultWarpEndpointScanner
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointProbe
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointScanner
import com.poyka.ripdpi.service.provider.warp.enrollment.DefaultWarpCredentialProfileMutationService
import com.poyka.ripdpi.service.provider.warp.enrollment.DefaultWarpEnrollmentFlowService
import com.poyka.ripdpi.service.provider.warp.enrollment.DefaultWarpEnrollmentOrchestrator
import com.poyka.ripdpi.service.provider.warp.enrollment.DefaultWarpProfileActivationService
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpBootstrapProxyRunner
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpCredentialProfileMutationService
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpEnrollmentFlowService
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpEnrollmentOrchestrator
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpProfileActivationService
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class WarpEnrollmentBindingsModule {
    @Binds
    @Singleton
    internal abstract fun bindWarpBootstrapProxyRunner(
        runner: ManagedWarpBootstrapProxyRunner,
    ): WarpBootstrapProxyRunner

    @Binds
    @Singleton
    abstract fun bindWarpEndpointScanner(scanner: DefaultWarpEndpointScanner): WarpEndpointScanner

    @Binds
    @Singleton
    abstract fun bindWarpEndpointProbe(probe: DefaultWarpEndpointProbe): WarpEndpointProbe

    @Binds
    @Singleton
    abstract fun bindWarpEndpointProbeBindings(bindings: RipDpiWarpNativeBindings): RipDpiWarpEndpointProbeBindings

    @Binds
    @Singleton
    abstract fun bindWarpProfileActivationService(
        service: DefaultWarpProfileActivationService,
    ): WarpProfileActivationService

    @Binds
    @Singleton
    abstract fun bindWarpEnrollmentFlowService(service: DefaultWarpEnrollmentFlowService): WarpEnrollmentFlowService

    @Binds
    @Singleton
    abstract fun bindWarpCredentialProfileMutationService(
        service: DefaultWarpCredentialProfileMutationService,
    ): WarpCredentialProfileMutationService

    @Binds
    @Singleton
    abstract fun bindWarpEnrollmentOrchestrator(
        orchestrator: DefaultWarpEnrollmentOrchestrator,
    ): WarpEnrollmentOrchestrator
}
