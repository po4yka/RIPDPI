package com.poyka.ripdpi.service.runtime.wiring

import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisorFactory
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisorFactory
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.supervisor.RuleServerRelays
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisorFactory
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorFactory
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.session.ProxyServiceSessionComponent
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import com.poyka.ripdpi.service.session.ServiceSessionScope
import com.poyka.ripdpi.service.session.VpnServiceSessionComponent
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

@Module
@InstallIn(ProxyServiceSessionComponent::class)
internal object ProxySupervisorModule {
    @Provides
    @ServiceSessionScope
    fun provideUpstreamRelaySupervisor(
        host: ServiceCoordinatorHost,
        factory: UpstreamRelaySupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): UpstreamRelaySupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Proxy,
        )

    @Provides
    @ServiceSessionScope
    fun provideRuleServerRelays(
        host: ServiceCoordinatorHost,
        factory: UpstreamRelaySupervisorFactory,
        profileStore: RelayProfileStore,
        dispatchers: AppCoroutineDispatchers,
    ): RuleServerRelays =
        RuleServerRelays(profileStore) {
            factory.create(host.serviceScope, dispatchers.io, RelayRuntimeNetworkMode.Proxy)
        }

    @Provides
    @ServiceSessionScope
    fun provideWarpRuntimeSupervisor(
        host: ServiceCoordinatorHost,
        factory: WarpRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): WarpRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Proxy,
        )

    @Provides
    @ServiceSessionScope
    fun provideProxyAmneziaWgRuntimeSupervisor(
        host: ServiceCoordinatorHost,
        factory: AmneziaWgRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): AmneziaWgRuntimeSupervisor = factory.create(scope = host.serviceScope, dispatcher = dispatchers.io)

    @Provides
    @ServiceSessionScope
    fun provideProxyRuntimeSupervisor(
        host: ServiceCoordinatorHost,
        factory: ProxyRuntimeSupervisorFactory,
        networkSnapshotProvider: NativeNetworkSnapshotProvider,
        dispatchers: AppCoroutineDispatchers,
    ): ProxyRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkSnapshotProvider = networkSnapshotProvider,
            appliesPendingHostAutolearnErase = true,
        )
}

@Module
@InstallIn(VpnServiceSessionComponent::class)
internal object VpnSupervisorModule {
    @Provides
    @ServiceSessionScope
    fun provideVpnUpstreamRelaySupervisor(
        host: VpnCoordinatorHost,
        factory: UpstreamRelaySupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): UpstreamRelaySupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Vpn,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnRuleServerRelays(
        host: VpnCoordinatorHost,
        factory: UpstreamRelaySupervisorFactory,
        profileStore: RelayProfileStore,
        dispatchers: AppCoroutineDispatchers,
    ): RuleServerRelays =
        RuleServerRelays(profileStore) {
            factory.create(host.serviceScope, dispatchers.io, RelayRuntimeNetworkMode.Vpn)
        }

    @Provides
    @ServiceSessionScope
    fun provideVpnWarpRuntimeSupervisor(
        host: VpnCoordinatorHost,
        factory: WarpRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): WarpRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Vpn,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnAmneziaWgRuntimeSupervisor(
        host: VpnCoordinatorHost,
        factory: AmneziaWgRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): AmneziaWgRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            resolveWsEndpoint = { hostname ->
                val lookup = host.serviceScope.async(dispatchers.io) { host.resolveHost(hostname).toList() }
                try {
                    withTimeoutOrNull(AwgBootstrapTimeoutMillis) { lookup.await() }
                        ?: error("AmneziaWG WS underlay bootstrap timed out")
                } finally {
                    lookup.cancel()
                }
            },
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnProxyRuntimeSupervisor(
        host: VpnCoordinatorHost,
        factory: ProxyRuntimeSupervisorFactory,
        networkSnapshotProvider: NativeNetworkSnapshotProvider,
        dispatchers: AppCoroutineDispatchers,
    ): ProxyRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkSnapshotProvider = networkSnapshotProvider,
            appliesPendingHostAutolearnErase = true,
        )
}

private const val AwgBootstrapTimeoutMillis = 10_000L
