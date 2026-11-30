package com.poyka.ripdpi.service.runtime.vpn.tunnel

import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.runtime.session.VpnTunnelBuilderHost
import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelSession
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

interface VpnTunnelSessionProvider {
    suspend fun establish(
        host: VpnTunnelBuilderHost,
        dns: String,
        ipv6: Boolean,
        appRoutingPlan: VpnAppRoutingPlan,
        interfaceSettings: AppSettings,
        httpProxyPort: Int? = null,
        networkParameters: VpnTunnelNetworkParameters = host.currentTunnelNetworkParameters(),
        profileInterface: VpnProfileInterface? = null,
    ): VpnTunnelSession
}

@Singleton
class DefaultVpnTunnelSessionProvider
    @Inject
    constructor() : VpnTunnelSessionProvider {
        override suspend fun establish(
            host: VpnTunnelBuilderHost,
            dns: String,
            ipv6: Boolean,
            appRoutingPlan: VpnAppRoutingPlan,
            interfaceSettings: AppSettings,
            httpProxyPort: Int?,
            networkParameters: VpnTunnelNetworkParameters,
            profileInterface: VpnProfileInterface?,
        ): VpnTunnelSession {
            val descriptor =
                host
                    .createTunnelBuilder(
                        dns,
                        ipv6,
                        appRoutingPlan,
                        interfaceSettings,
                        httpProxyPort,
                        networkParameters,
                        profileInterface,
                    ).establish()
                    ?: error("VPN connection failed")
            return descriptor
        }
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class VpnTunnelSessionProviderModule {
    @Binds
    @Singleton
    abstract fun bindVpnTunnelSessionProvider(provider: DefaultVpnTunnelSessionProvider): VpnTunnelSessionProvider
}
