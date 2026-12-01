package com.poyka.ripdpi.service.runtime.bootstrap

import com.poyka.ripdpi.data.runtime.ApplicationIoScope
import com.poyka.ripdpi.service.provider.warp.WarpBootstrapLoopbackPortAllocator
import com.poyka.ripdpi.service.provider.warp.WarpBootstrapProxyRuntimePolicy
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpBootstrapProxyConfig
import com.poyka.ripdpi.service.provider.warp.enrollment.WarpBootstrapProxyRunner
import com.poyka.ripdpi.service.runtime.wiring.BootstrapProxyRuntimeSupervisorSessionFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class ManagedWarpBootstrapProxyRunner
    @Inject
    constructor(
        private val portAllocator: WarpBootstrapLoopbackPortAllocator,
        private val runtimePolicy: WarpBootstrapProxyRuntimePolicy,
        private val bootstrapProxyRuntimeSupervisorSessionFactory: BootstrapProxyRuntimeSupervisorSessionFactory,
        @param:ApplicationIoScope private val scope: CoroutineScope,
    ) : WarpBootstrapProxyRunner {
        override suspend fun <T> withBootstrapProxy(block: suspend (WarpBootstrapProxyConfig?) -> T): T {
            val bootstrapPort = portAllocator.reserve()
            val bootstrapPreferences = runtimePolicy.preferencesFor(bootstrapPort)
            val bootstrapScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
            try {
                val proxyRuntimeSupervisor =
                    bootstrapProxyRuntimeSupervisorSessionFactory.create(bootstrapScope)
                proxyRuntimeSupervisor.start(preferences = bootstrapPreferences, onUnexpectedExit = {})
                val result = runCatching { block(WarpBootstrapProxyConfig(host = LoopbackHost, port = bootstrapPort)) }
                // Stop even when the caller was cancelled, and never let a cleanup failure hide its outcome.
                val stopFailure =
                    withContext(NonCancellable) { runCatching { proxyRuntimeSupervisor.stop() }.exceptionOrNull() }
                result.exceptionOrNull()?.let { failure ->
                    stopFailure?.let(failure::addSuppressed)
                    throw failure
                }
                stopFailure?.let { throw it }
                return result.getOrThrow()
            } finally {
                bootstrapScope.cancel()
            }
        }

        private companion object {
            private const val LoopbackHost = "127.0.0.1"
        }
    }
