package com.poyka.ripdpi.service.runtime.wiring

import com.poyka.ripdpi.core.xray.XrayProviderOrchestrator
import com.poyka.ripdpi.core.xray.XrayRuntimeOwner
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.xray.DurableXrayProfileStore
import com.poyka.ripdpi.data.profile.xray.XrayProviderProbeCoordinator
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionStore
import com.poyka.ripdpi.data.status.VpnProviderKind
import com.poyka.ripdpi.data.xray.XrayConfigRenderer
import com.poyka.ripdpi.service.protect.VpnServiceXrayProtectController
import com.poyka.ripdpi.service.provider.xray.XrayProviderDiagnosticsProbeRunner
import com.poyka.ripdpi.service.provider.xray.XrayProviderRouteBuilder
import com.poyka.ripdpi.service.provider.xray.XrayProviderSnapshotDeriver
import com.poyka.ripdpi.service.provider.xray.XrayRenderedConfigHolder
import com.poyka.ripdpi.service.provider.xray.XraySelectedProfile
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParamsHolder
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.ServiceSessionScope
import com.poyka.ripdpi.service.session.VpnServiceSessionComponent
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import kotlinx.coroutines.withTimeoutOrNull

@Module
@InstallIn(VpnServiceSessionComponent::class)
internal object XrayProviderSessionModule {
    @Provides
    @ServiceSessionScope
    fun provideXrayProviderSessionController(
        configurationIdentities: RuntimeConfigurationIdentityFactory,
        profileMutations: ProfileMutationCoordinator,
        host: VpnCoordinatorHost,
        selectionStore: XrayProviderSelectionStore,
        profileStore: DurableXrayProfileStore,
        xrayRuntimeOwner: XrayRuntimeOwner,
        vpnTunnelRuntime: VpnTunnelRuntime,
        protectController: VpnServiceXrayProtectController,
        orchestrator: XrayProviderOrchestrator,
        startParamsHolder: XrayTunnelStartParamsHolder,
        renderedConfigHolder: XrayRenderedConfigHolder,
        probeCoordinator: XrayProviderProbeCoordinator,
    ): XrayProviderSessionController {
        val controller =
            XrayProviderSessionController(
                tunnelReady = vpnTunnelRuntime::requireReadyEvidence,
                configurationIdentities = configurationIdentities,
                readSelectedProfile = {
                    profileMutations.readRecovered {
                        val selection = selectionStore.current()
                        XraySelectedProfile(
                            selection,
                            if (selection.kind ==
                                VpnProviderKind.Xray
                            ) {
                                profileStore.load(selection.activeProfileId)
                            } else {
                                null
                            },
                        )
                    }
                },
                routeBuilder =
                    XrayProviderRouteBuilder(
                        resolveEndpoint = { hostname ->
                            withTimeoutOrNull(XrayBootstrapTimeoutMillis) {
                                xrayRuntimeOwner
                                    .resolveEndpoint {
                                        host.resolveHost(hostname).toList()
                                    }.await()
                            } ?: error("Xray relay bootstrap timed out")
                        },
                        renderer = XrayConfigRenderer(),
                    ),
                orchestrator = orchestrator,
                snapshotDeriver = XrayProviderSnapshotDeriver(),
                probeRunner = XrayProviderDiagnosticsProbeRunner(),
                startParamsHolder = startParamsHolder,
                runtimeOwner = xrayRuntimeOwner,
                renderedConfigSink = { config ->
                    renderedConfigHolder.current = config
                    if (config != null) {
                        protectController.clearLastFailure()
                    }
                },
                lastProtectFailureDetail = { protectController.lastFailureDetail },
                probeCoordinator = probeCoordinator,
            )
        protectController.providerGenerationProvider = controller::currentGenerationIfActive
        return controller
    }
}

private const val XrayBootstrapTimeoutMillis = 5_000L
