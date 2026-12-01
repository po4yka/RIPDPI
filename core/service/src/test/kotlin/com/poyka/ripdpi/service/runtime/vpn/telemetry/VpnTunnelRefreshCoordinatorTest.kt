package com.poyka.ripdpi.service.runtime.vpn.telemetry

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.DiagnosticsInPathRouteLease
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingAction
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRuleOrigin
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeCommandSupersededException
import com.poyka.ripdpi.service.policy.requested.RequestedRuntimeConfiguration
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnDnsPolicyCoordinator
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnResolverRefreshPlanner
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.session.VpnLocalProxyUsername
import com.poyka.ripdpi.service.testsupport.TestAppSettingsRepository
import com.poyka.ripdpi.service.testsupport.TestConnectionPolicyResolver
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsBlockedPathStore
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsPathPreferenceStore
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestProxyGroupRepository
import com.poyka.ripdpi.service.testsupport.TestResolverOverrideStore
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridge
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridgeFactory
import com.poyka.ripdpi.service.testsupport.TestVpnServiceHost
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSession
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSessionProvider
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import com.poyka.ripdpi.service.vpn.dns.VpnEncryptedDnsFailoverController
import com.poyka.ripdpi.service.vpn.route.VpnRouteLifecycleReceiptStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnTunnelRefreshCoordinatorTest {
    @Test
    fun staleRuntimeGenerationDoesNotReceiveRefreshFailure() =
        runTest {
            val initialSettings = AppSettingsSerializer.defaultValue
            val events = mutableListOf<String>()
            val originalSession = TestVpnTunnelSession(events = events)
            val sessionProvider =
                TestVpnTunnelSessionProvider(
                    events = events,
                    session = originalSession,
                )
            val runtime =
                VpnTunnelRuntime(
                    vpnHost = TestVpnServiceHost(backgroundScope),
                    appSettingsRepository = TestAppSettingsRepository(initialSettings),
                    proxyGroupRepository = TestProxyGroupRepository(),
                    tun2SocksBridgeFactory = TestTun2SocksBridgeFactory(TestTun2SocksBridge(events)),
                    vpnTunnelSessionProvider = sessionProvider,
                )
            runtime.start(
                activeDns = initialSettings.activeDnsSettings(),
                overrideReason = null,
                logContext = null,
                localProxyEndpoint = localProxyEndpoint,
                configurationInput = runtime.captureConfigurationInput(),
            )
            val staleSession = VpnRuntimeSession(runtimeId = "stale")
            runtime.publishInPathLease(staleSession, localProxyEndpoint)
            var activeSession: VpnRuntimeSession = staleSession
            val state = TestRefreshState(localProxyEndpoint) { activeSession }
            val failures = mutableListOf<String>()
            val updates = mutableListOf<String>()
            val resolver =
                TestConnectionPolicyResolver(
                    sampleResolution(
                        mode = Mode.VPN,
                        settings = plainDnsSettings,
                        activeDns = plainDnsSettings.activeDnsSettings(),
                    ),
                )
            val overrides = TestResolverOverrideStore()
            val coordinator =
                VpnTunnelRefreshCoordinator(
                    dependencies = buildRefreshDependencies(runtime, resolver, overrides),
                    state = state,
                    callbacks =
                        object : VpnTunnelRefreshCallbacks {
                            override fun beginDnsRefresh(
                                session: VpnRuntimeSession,
                                resolution: ConnectionPolicyResolution,
                            ) = Unit

                            override fun confirmDnsRefresh(
                                session: VpnRuntimeSession,
                                resolution: ConnectionPolicyResolution,
                            ) = Unit

                            override suspend fun recomposeRuntimeForPolicyChange(
                                session: VpnRuntimeSession,
                                resolution: ConnectionPolicyResolution,
                            ) = Unit

                            override fun updateRuntimeDnsState(
                                session: VpnRuntimeSession,
                                resolution: ConnectionPolicyResolution,
                            ) {
                                updates += session.runtimeId
                            }

                            override suspend fun failTunnelRefresh(
                                session: VpnRuntimeSession,
                                error: Exception,
                            ) {
                                failures += session.runtimeId
                            }
                        },
                )
            sessionProvider.beforeEstablish = {
                activeSession = VpnRuntimeSession(runtimeId = "current")
                sessionProvider.establishFailure = IllegalStateException("stale rebuild failed")
            }

            coordinator.refreshIfNeeded(staleSession)

            assertEquals(null, staleSession.diagnosticsInPathRouteLease)
            assertTrue(failures.isEmpty())
            assertTrue(updates.isEmpty())
            assertEquals(ServiceStatus.Connected, state.status())
            assertFalse(originalSession.closed)
            assertTrue(runtime.isForwarding)
            sessionProvider.beforeEstablish = null
            runtime.stop()
        }

    @Test
    fun effectivePackageRouteChangesRebuildExactlyOncePerGeneration() =
        runTest {
            with(routingRefreshFixture()) {
                val initialPolicyResolutions = host.appRoutingPlanResolutions
                repeat(3) { coordinator.refreshIfNeeded(session) }
                assertEquals(initialPolicyResolutions, host.appRoutingPlanResolutions)

                groups.update(proxyGroup(listOf(initialRule), name = "Metadata only"))
                coordinator.refreshIfNeeded(session, interfacePolicyChangeObserved = true)
                assertEquals(1, events.count { it == "vpn:establish" })

                groups.update(proxyGroup(listOf(packageRule("com.example.b")), name = "Metadata only"))
                resolver.enqueue(refreshResolution(runtime, initialSettings))
                sessionProvider.session = TestVpnTunnelSession(tunFd = 8, events = events)
                listOf(
                    async { coordinator.refreshIfNeeded(session, interfacePolicyChangeObserved = true) },
                    async { coordinator.refreshIfNeeded(session, interfacePolicyChangeObserved = true) },
                ).awaitAll()
                assertEquals(1, events.count { it == "vpn:establish" })
                assertEquals(listOf(initialRule), host.lastPackageRoutingRules.toList())
                assertEquals(originalLease, session.diagnosticsInPathRouteLease)
                // Explicit transport apply consumes the newly saved rule and advances the actual lease.
                session.revokeInPathLease()
                runtime.rebuild(
                    initialSettings.activeDnsSettings(),
                    null,
                    null,
                    localProxyEndpoint,
                    configurationInput = runtime.captureConfigurationInput(),
                )
                runtime.publishInPathLease(session, localProxyEndpoint)
                assertEquals(2, events.count { it == "vpn:establish" })
                assertEquals(listOf(packageRule("com.example.b")), host.lastPackageRoutingRules.toList())
                assertEquals(listOf(null), leasesDuringEstablish)
                val rebuiltLease = requireNotNull(session.diagnosticsInPathRouteLease)
                assertEquals(receiptStore.capture().lifecycle?.generation, rebuiltLease.routeGeneration)
                assertTrue(rebuiltLease.routeGeneration > originalLease.routeGeneration)
                assertEquals(null, rebuiltLease.issuedRevision)

                coordinator.refreshIfNeeded(session, interfacePolicyChangeObserved = true)
                assertEquals(2, events.count { it == "vpn:establish" })

                groups.delete(
                    com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitDeletion,
                        com.poyka.ripdpi.data.runtime.state
                            .PauseAuthorityRef(0),
                    ),
                    "group-1",
                )
                resolver.enqueue(refreshResolution(runtime, initialSettings))
                sessionProvider.session = TestVpnTunnelSession(tunFd = 9, events = events)
                coordinator.refreshIfNeeded(session, interfacePolicyChangeObserved = true)

                assertEquals(2, events.count { it == "vpn:establish" })
                assertEquals(listOf(packageRule("com.example.b")), host.lastPackageRoutingRules.toList())
                session.revokeInPathLease()
                runtime.rebuild(
                    initialSettings.activeDnsSettings(),
                    null,
                    null,
                    localProxyEndpoint,
                    configurationInput = runtime.captureConfigurationInput(),
                )
                runtime.publishInPathLease(session, localProxyEndpoint)
                assertEquals(3, events.count { it == "vpn:establish" })
                assertTrue(host.lastPackageRoutingRules.isEmpty())
                assertEquals(listOf(null, null), leasesDuringEstablish)
                assertTrue(updates.isEmpty())
                runtime.stop()
            }
        }

    @Test
    fun forcedRebuildReplacesTheTunnelWithoutADnsChange() =
        runTest {
            with(routingRefreshFixture()) {
                coordinator.refreshIfNeeded(session)
                val establishedBefore = events.count { it == "vpn:establish" }

                coordinator.refreshIfNeeded(session, forceTunnelRebuild = true)

                assertEquals(establishedBefore + 1, events.count { it == "vpn:establish" })
                runtime.stop()
            }
        }

    @Test
    fun dnsOnlyRefreshPreservesConsumedSharedUpstream() =
        runTest {
            with(routingRefreshFixture(sharedProxyPath = true)) {
                assertTrue(runtime.requireReadyEvidence().sharedProxyPath)
                resolver.enqueue(refreshResolution(runtime, plainDnsSettings))
                sessionProvider.session = TestVpnTunnelSession(tunFd = 8, events = events)
                coordinator.refreshIfNeeded(session)
                assertEquals(2, events.count { it == "vpn:establish" })
                assertTrue(runtime.requireReadyEvidence().sharedProxyPath)
                assertEquals(plainDnsSettings.activeDnsSettings(), runtime.requireReadyEvidence().resolverDns)
                runtime.stop()
            }
        }

    @Test
    fun supersededRefreshLeavesTheTunnelAndRunsAgainOnTheNextPoll() =
        runTest {
            var superseded = true
            with(routingRefreshFixture(beginDns = { if (superseded) throw RuntimeCommandSupersededException() })) {
                // A newer explicit command took the runtime authority and changed the saved DNS.
                resolver.enqueue(refreshResolution(runtime, plainDnsSettings))
                coordinator.refreshIfNeeded(session)
                assertEquals(1, events.count { it == "vpn:establish" })
                assertTrue(updates.isEmpty())
                assertEquals(originalLease, session.diagnosticsInPathRouteLease)

                // The newer command ended without applying the saved DNS; the next telemetry poll applies it.
                superseded = false
                resolver.enqueue(refreshResolution(runtime, plainDnsSettings))
                sessionProvider.session = TestVpnTunnelSession(tunFd = 8, events = events)
                coordinator.refreshIfNeeded(session)
                assertEquals(2, events.count { it == "vpn:establish" })
                assertEquals(plainDnsSettings.activeDnsSettings(), runtime.requireReadyEvidence().resolverDns)
                runtime.stop()
            }
        }

    @Test
    fun rejectedClaimWithoutANewerCommandStillFailsTheSession() =
        runTest {
            val failures = mutableListOf<Exception>()
            with(
                routingRefreshFixture(
                    beginDns = { error("Runtime command claim rejected") },
                    onFailure = { failures += it },
                ),
            ) {
                resolver.enqueue(refreshResolution(runtime, plainDnsSettings))
                coordinator.refreshIfNeeded(session)
                assertEquals(1, failures.size)
                assertEquals(1, events.count { it == "vpn:establish" })
                runtime.stop()
            }
        }

    @Test
    fun dnsRefreshThatNeedsProxiedEncryptedDnsRebuildsTheTunnelOnAUnixProxy() =
        runTest {
            with(routingRefreshFixture(endpoint = unixEndpoint)) {
                resolver.enqueue(proxiedEncryptedDnsResolution(runtime, initialSettings))
                sessionProvider.session = TestVpnTunnelSession(tunFd = 8, events = events)

                coordinator.refreshIfNeeded(session, forceTunnelRebuild = true)

                assertEquals(listOf("current"), updates)
                assertEquals(2, events.count { it == "vpn:establish" })
                runtime.stop()
            }
        }

    private suspend fun proxiedEncryptedDnsResolution(
        runtime: VpnTunnelRuntime,
        settings: com.poyka.ripdpi.proto.AppSettings,
    ): ConnectionPolicyResolution =
        refreshResolution(runtime, settings).let { it.copy(activeDns = it.activeDns.copy(routeThroughProxy = true)) }

    private suspend fun kotlinx.coroutines.test.TestScope.routingRefreshFixture(
        sharedProxyPath: Boolean = false,
        beginDns: () -> Unit = {},
        onFailure: (Exception) -> Unit = { throw AssertionError("Unexpected refresh failure", it) },
        endpoint: LocalProxyEndpoint = localProxyEndpoint,
    ): RoutingRefreshFixture {
        val initialSettings = AppSettingsSerializer.defaultValue
        val events = mutableListOf<String>()
        val initialRule = packageRule("com.example.a")
        val groups = TestProxyGroupRepository(listOf(proxyGroup(listOf(initialRule))))
        val receiptStore = VpnRouteLifecycleReceiptStore()
        val host =
            TestVpnServiceHost(backgroundScope).apply {
                appRoutingPlanResolver = { _, rules, _ ->
                    VpnAppRoutingPlan.AllowOnly(rules.mapTo(linkedSetOf()) { it.packageName })
                }
            }
        val sessionProvider =
            TestVpnTunnelSessionProvider(
                events = events,
                session = TestVpnTunnelSession(tunFd = 7, events = events),
            )
        val runtime =
            VpnTunnelRuntime(
                vpnHost = host,
                appSettingsRepository = TestAppSettingsRepository(initialSettings),
                proxyGroupRepository = groups,
                routeLifecycleReceiptStore = receiptStore,
                tun2SocksBridgeFactory = TestTun2SocksBridgeFactory(TestTun2SocksBridge(events)),
                vpnTunnelSessionProvider = sessionProvider,
            )
        runtime.start(
            activeDns = initialSettings.activeDnsSettings(),
            overrideReason = null,
            logContext = null,
            localProxyEndpoint = endpoint,
            configurationInput = runtime.captureConfigurationInput(),
            sharedProxyPath = sharedProxyPath,
        )
        val session = VpnRuntimeSession(runtimeId = "current")
        runtime.publishInPathLease(session, endpoint)
        val originalLease = requireNotNull(session.diagnosticsInPathRouteLease)
        val leasesDuringEstablish = mutableListOf<DiagnosticsInPathRouteLease?>()
        sessionProvider.beforeEstablish = { leasesDuringEstablish += session.diagnosticsInPathRouteLease }
        val state = TestRefreshState(endpoint) { session }
        val updates = mutableListOf<String>()
        val resolver =
            TestConnectionPolicyResolver(
                sampleResolution(
                    mode = Mode.VPN,
                    settings = initialSettings,
                    activeDns = initialSettings.activeDnsSettings(),
                ),
            )
        val overrides = TestResolverOverrideStore()
        val coordinator =
            buildRefreshCoordinator(runtime, state, resolver, overrides, updates, beginDns, onFailure)

        return RoutingRefreshFixture(
            initialSettings,
            events,
            initialRule,
            groups,
            receiptStore,
            host,
            sessionProvider,
            runtime,
            session,
            originalLease,
            leasesDuringEstablish,
            updates,
            resolver,
            coordinator,
        )
    }

    private class RoutingRefreshFixture(
        val initialSettings: com.poyka.ripdpi.proto.AppSettings,
        val events: MutableList<String>,
        val initialRule: com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule,
        val groups: TestProxyGroupRepository,
        val receiptStore: VpnRouteLifecycleReceiptStore,
        val host: TestVpnServiceHost,
        val sessionProvider: TestVpnTunnelSessionProvider,
        val runtime: VpnTunnelRuntime,
        val session: VpnRuntimeSession,
        val originalLease: DiagnosticsInPathRouteLease,
        val leasesDuringEstablish: MutableList<DiagnosticsInPathRouteLease?>,
        val updates: MutableList<String>,
        val resolver: TestConnectionPolicyResolver,
        val coordinator: VpnTunnelRefreshCoordinator,
    )

    private fun buildRefreshDependencies(
        runtime: VpnTunnelRuntime,
        resolver: TestConnectionPolicyResolver,
        overrides: TestResolverOverrideStore,
    ): VpnTunnelRefreshDependencies =
        object : VpnTunnelRefreshDependencies {
            override val mutex = Mutex()
            override val vpnTunnelRuntime = runtime
            override val dnsPolicyCoordinator =
                VpnDnsPolicyCoordinator(
                    resolverRefreshPlanner =
                        VpnResolverRefreshPlanner(
                            connectionPolicyResolver = resolver,
                            resolverOverrideStore = overrides,
                        ),
                    encryptedDnsFailoverController =
                        VpnEncryptedDnsFailoverController(
                            resolverOverrideStore = overrides,
                            networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                            networkDnsBlockedPathStore = TestNetworkDnsBlockedPathStore(),
                            networkFingerprintProvider =
                                TestNetworkFingerprintProvider(sampleFingerprint()),
                            clock = TestServiceClock(),
                        ),
                )
        }

    private fun buildRefreshCoordinator(
        runtime: VpnTunnelRuntime,
        state: VpnTelemetryStateAccess,
        resolver: TestConnectionPolicyResolver,
        overrides: TestResolverOverrideStore,
        updates: MutableList<String>,
        beginDns: () -> Unit = {},
        onFailure: (Exception) -> Unit = { throw AssertionError("Unexpected refresh failure", it) },
    ): VpnTunnelRefreshCoordinator =
        VpnTunnelRefreshCoordinator(
            dependencies = buildRefreshDependencies(runtime, resolver, overrides),
            state = state,
            callbacks =
                object : VpnTunnelRefreshCallbacks {
                    override fun beginDnsRefresh(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) = beginDns()

                    override fun confirmDnsRefresh(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) = Unit

                    override suspend fun recomposeRuntimeForPolicyChange(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) {
                        updates += "recompose"
                    }

                    override fun updateRuntimeDnsState(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) {
                        updates += session.runtimeId
                    }

                    override suspend fun failTunnelRefresh(
                        session: VpnRuntimeSession,
                        error: Exception,
                    ) = onFailure(error)
                },
        )

    private suspend fun refreshResolution(
        runtime: VpnTunnelRuntime,
        settings: com.poyka.ripdpi.proto.AppSettings,
    ): ConnectionPolicyResolution {
        val resolution =
            sampleResolution(mode = Mode.VPN, settings = settings, activeDns = settings.activeDnsSettings())
        val captured = resolution.requestedConfiguration
        return resolution.copy(
            requestedConfiguration =
                RequestedRuntimeConfiguration(
                    captured.identity,
                    captured.relayInputs,
                    captured.selection,
                    captured.dns,
                    captured.strategy,
                    runtime.captureConfigurationInput(),
                    captured.frozenTransportMaterial,
                    captured.frozenDnsMaterial,
                    captured.frozenWarpMaterial,
                    captured.warpReference,
                ),
        )
    }

    private class TestRefreshState(
        private val endpoint: LocalProxyEndpoint,
        private val sessionProvider: () -> VpnRuntimeSession?,
    ) : VpnTelemetryStateAccess {
        override fun status(): ServiceStatus = ServiceStatus.Connected

        override fun stopping(): Boolean = false

        override fun runtimeSession(): VpnRuntimeSession? = sessionProvider()

        override fun currentLocalProxyEndpoint(): LocalProxyEndpoint = endpoint

        override fun currentNetworkHandoverState(): String? = null

        override fun applyPendingNetworkHandoverClass(snapshot: NativeRuntimeSnapshot): NativeRuntimeSnapshot = snapshot
    }

    private companion object {
        const val TestLocalProxyAuth = "alpha-123"

        val plainDnsSettings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModePlainUdp)
                .setDnsIp("8.8.8.8")
                .build()

        val unixEndpoint =
            LocalProxyEndpoint(
                host = "",
                port = 0,
                username = VpnLocalProxyUsername,
                password = TestLocalProxyAuth,
                unixPath = "/data/user/0/app/files/px-0123",
            )

        val localProxyEndpoint =
            LocalProxyEndpoint(
                host = "127.0.0.1",
                port = 18080,
                username = VpnLocalProxyUsername,
                password = TestLocalProxyAuth,
            )

        fun packageRule(packageName: String): PackageRoutingRule =
            PackageRoutingRule(
                packageName = packageName,
                action = PackageRoutingAction.VIA_TUN,
                origin = PackageRoutingRuleOrigin.Subscription("sub-1"),
            )

        fun proxyGroup(
            rules: List<PackageRoutingRule>,
            name: String = "Imported",
        ): ProxyGroup =
            ProxyGroup(
                id = "group-1",
                name = name,
                type = ProxyGroupType.SUBSCRIPTION,
                order = 0,
                isSelector = true,
                packageRoutingRules = rules,
            )
    }
}
