package com.poyka.ripdpi.diagnostics.application.planning

import android.app.Application
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.data.network.AndroidLocalNetworkAccess
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.diagnostics.application.execution.preparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.application.startedSessionId
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskFamily
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.contract.engine.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.contract.profile.seedDefaultProfile
import com.poyka.ripdpi.diagnostics.domain.decodeEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toEngineScanReportWire
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.evidence.context.DiagnosticsProfileTargets
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkDiagnosticsBridgeFactory
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsProfileRequestJson
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.export.createDiagnosticsServices
import com.poyka.ripdpi.diagnostics.finalization.withLocalNetworkDeferrals
import com.poyka.ripdpi.diagnostics.model.CircumventionTarget
import com.poyka.ripdpi.diagnostics.model.DiagnosticsOutcomeBucket
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.ServiceTarget
import com.poyka.ripdpi.diagnostics.model.TcpTarget
import com.poyka.ripdpi.diagnostics.model.TelegramDcEndpoint
import com.poyka.ripdpi.diagnostics.model.TelegramTarget
import com.poyka.ripdpi.diagnostics.model.ThroughputTarget
import com.poyka.ripdpi.diagnostics.model.probe.Http3ProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.PmtuProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@LooperMode(LooperMode.Mode.PAUSED)
class DiagnosticsLocalNetworkPreflightTest {
    @Test
    fun `invalid QUIC Initial targets reach native input validation without permission deferrals`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            val targets =
                listOf(
                    QuicTarget(host = "192.168.50.2", port = 0),
                    QuicTarget(host = "bad label.example", connectIp = "192.168.50.3"),
                )
            val request =
                EngineScanRequestWire(
                    profileId = "invalid-quic",
                    displayName = "Invalid QUIC",
                    pathMode = ScanPathMode.RAW_PATH,
                    quicTargets = targets,
                    probeTasks = targets.map { EngineProbeTaskWire(EngineProbeTaskFamily.QUIC, it.host, it.host) },
                )

            val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

            assertEquals(request, admission.request)
            assertEquals(emptyList<ProbeResult>(), admission.deferred)
        }

    @Test
    fun `raw probe families defer local endpoints without removing same-id public TCP task`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
            val localIp = "192.168.50.2"
            val base =
                EngineScanRequestWire(
                    profileId = "mixed-families",
                    displayName = "Mixed probe families",
                    pathMode = ScanPathMode.RAW_PATH,
                )
            val cases = localProbeFamilyRequests(localIp, base)

            for ((family, localRequest) in cases) {
                val targetId =
                    if (family ==
                        EngineProbeTaskFamily.TELEGRAM
                    ) {
                        "telegram"
                    } else {
                        localRequest.tlsHopComparison?.targetId ?: localRequest.pmtuProbe?.host ?: localIp
                    }
                val publicTarget = TcpTarget(id = targetId, provider = "public", ip = "8.8.8.8")
                val publicTask = EngineProbeTaskWire(EngineProbeTaskFamily.TCP, targetId, "Public TCP")
                val localTask = EngineProbeTaskWire(family, targetId, "Local target")
                val localTasks =
                    if (family == EngineProbeTaskFamily.DNS) {
                        listOf(
                            localTask,
                            EngineProbeTaskWire(EngineProbeTaskFamily.DOH_JSON_SURVEY, targetId, "JSON survey"),
                        )
                    } else {
                        listOf(localTask)
                    }
                val expected = base.copy(tcpTargets = listOf(publicTarget), probeTasks = listOf(publicTask))
                val request =
                    localRequest.copy(
                        tcpTargets = listOf(publicTarget),
                        probeTasks = listOf(publicTask) + localTasks,
                    )

                val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

                assertEquals("$family must preserve only public TCP", expected, admission.request)
                assertEquals("$family must defer once per target", 1, admission.deferred.size)
                val deferred = admission.deferred.single()
                assertEquals(targetId, deferred.target)
                assertEquals("capability_skipped", deferred.outcome)
                val details = deferred.details.associate { it.key to it.value }
                assertEquals(LocalNetworkPermission, details["permission"])
                assertEquals("local_network_permission_required", details["reason"])
            }
        }

    @Test
    fun `malformed Telegram targets fail before local network admission`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
            val valid = TelegramTarget(mediaUrl = "https://192.168.50.2/", uploadIp = "192.168.50.3")
            val endpoint = TelegramDcEndpoint(ip = "2001:db8::1", label = "DC 1", port = 443)
            val malformedTargets =
                listOf(
                    valid.copy(mediaUrl = "https://[192.0.2.1]:443/"),
                    valid.copy(mediaUrl = "https://192.168.50.2:0/"),
                    valid.copy(uploadIp = "192.168.50.3:443"),
                    valid.copy(uploadSizeBytes = 0),
                    valid.copy(stallTimeoutMs = 0),
                    valid.copy(dcEndpoints = listOf(endpoint.copy(label = "DC|1"))),
                    valid.copy(dcEndpoints = listOf(endpoint, endpoint.copy(ip = "2001:0db8:0:0:0:0:0:1"))),
                )
            for (target in malformedTargets) {
                val request =
                    EngineScanRequestWire(
                        profileId = "malformed-telegram",
                        displayName = "Malformed Telegram",
                        pathMode = ScanPathMode.RAW_PATH,
                        telegramTarget = target,
                    )
                val result = runCatching { AndroidLocalNetworkAccess(context).prepareScanEndpoints(request) }
                assertTrue("malformed target must fail before a permission skip", result.isFailure)
            }
        }

    @Test
    fun `raw scan reads catalog host and port DNS servers as their address`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
            val publicServer = DnsTarget(domain = "public.example", udpServer = "8.8.8.8:53")
            val request =
                EngineScanRequestWire(
                    profileId = "catalog-dns",
                    displayName = "Catalog DNS servers",
                    pathMode = ScanPathMode.RAW_PATH,
                    dnsTargets =
                        listOf(
                            DnsTarget(domain = "lan.example", udpServer = "192.168.50.2:53"),
                            DnsTarget(domain = "lan6.example", udpServer = "[fd00::1]:5353"),
                            publicServer,
                        ),
                )

            val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

            assertEquals(listOf(publicServer), admission.request.dnsTargets)
        }

    @Test
    fun `JSON survey remains when another DNS candidate for the domain is admitted`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
            val request =
                EngineScanRequestWire(
                    profileId = "mixed-dns",
                    displayName = "Mixed DNS candidates",
                    pathMode = ScanPathMode.RAW_PATH,
                    dnsTargets =
                        listOf(
                            DnsTarget(domain = "Selected.Example", udpServer = "192.168.50.2"),
                            DnsTarget(domain = "selected.example", udpServer = "8.8.8.8"),
                        ),
                    probeTasks =
                        listOf(
                            EngineProbeTaskWire(EngineProbeTaskFamily.DNS, "Selected.Example", "DNS"),
                            EngineProbeTaskWire(
                                EngineProbeTaskFamily.DOH_JSON_SURVEY,
                                "Selected.Example",
                                "JSON survey",
                            ),
                        ),
                )

            val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

            assertEquals(1, admission.request.dnsTargets.size)
            assertEquals(
                EngineProbeTaskFamily.DOH_JSON_SURVEY,
                admission.request.probeTasks
                    .single()
                    .family,
            )
        }

    @Test
    fun `raw web scan defers LAN connect IP despite public edges and removes only its task`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            val publicTarget = DomainTarget(host = "8.8.8.8")
            val localTarget =
                DomainTarget(
                    host = "1.1.1.1",
                    connectIp = "192.168.50.2",
                    connectIps = listOf("8.8.4.4"),
                )
            val publicTask = EngineProbeTaskWire(EngineProbeTaskFamily.WEB, publicTarget.host, "Public WEB")
            val localTask = EngineProbeTaskWire(EngineProbeTaskFamily.WEB, localTarget.host, "LAN WEB")
            val request =
                EngineScanRequestWire(
                    profileId = "mixed-web",
                    displayName = "Mixed WEB targets",
                    pathMode = ScanPathMode.RAW_PATH,
                    domainTargets = listOf(publicTarget, localTarget),
                    probeTasks = listOf(publicTask, localTask),
                )

            val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

            assertEquals(
                request.copy(domainTargets = listOf(publicTarget), probeTasks = listOf(publicTask)),
                admission.request,
            )
            val deferred = admission.deferred.single()
            assertEquals(localTarget.host, deferred.target)
            assertEquals("capability_skipped", deferred.outcome)
            val details = deferred.details.associate { it.key to it.value }
            assertEquals(LocalNetworkPermission, details["permission"])
            assertEquals("local_network_permission_required", details["reason"])
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `controller executes public raw target and persists LAN permission deferral`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            val json = diagnosticsTestJson()
            val publicTarget = TcpTarget(id = "8.8.8.8", provider = "public", ip = "8.8.8.8")
            val localTarget = TcpTarget(id = "192.168.50.2", provider = "local", ip = "192.168.50.2")
            val stores = FakeDiagnosticsHistoryStores().apply { seedDefaultProfile(json) }
            stores.profilesState.value =
                listOf(
                    stores.profilesState.value.single().copy(
                        requestJson =
                            diagnosticsProfileRequestJson(
                                json = json,
                                profileId = "default",
                                displayName = "Mixed TCP targets",
                                targets = DiagnosticsProfileTargets(tcpTargets = listOf(publicTarget, localTarget)),
                            ),
                    ),
                )
            val bridgeFactory = FakeNetworkDiagnosticsBridgeFactory(json)
            val bridge = bridgeFactory.bridge
            bridge.afterStartScan = {
                bridge.enqueueReport(
                    ScanReport(
                        sessionId = requireNotNull(bridge.startedSessionId),
                        profileId = "default",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 20L,
                        summary = "Public target succeeded",
                        results = listOf(ProbeResult("tcp_connect", publicTarget.id, "success")),
                    ),
                )
            }
            val services =
                createDiagnosticsServices(
                    context = context,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = FakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = FakeDiagnosticsContextProvider(),
                    networkDiagnosticsBridgeFactory = bridgeFactory,
                    runtimeCoordinator = FakeDiagnosticsRuntimeCoordinator(),
                    serviceStateStore = FakeServiceStateStore(),
                    scope = backgroundScope,
                    controllerScope = this,
                    json = json,
                )

            val sessionId = services.scanController.startScan(ScanPathMode.RAW_PATH).startedSessionId()
            advanceUntilIdle()

            val forwarded =
                json.decodeFromString(
                    EngineScanRequestWire.serializer(),
                    requireNotNull(bridge.startedRequestJson),
                )
            assertEquals(listOf(publicTarget), forwarded.tcpTargets)
            val results = stores.getProbeResults(sessionId)
            assertEquals("success", results.single { it.target == publicTarget.id }.outcome)
            val deferred = results.single { it.target == localTarget.id }
            assertEquals("capability_skipped", deferred.outcome)
            val details =
                json
                    .decodeFromString(ListSerializer(ProbeDetail.serializer()), deferred.detailJson)
                    .associate { it.key to it.value }
            assertEquals(LocalNetworkPermission, details["permission"])
            assertEquals("local_network_permission_required", details["reason"])
            assertEquals("completed", stores.getScanSession(sessionId)?.status)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `cancellation persists LAN permission deferral in the partial report`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            val json = diagnosticsTestJson()
            val publicTarget = TcpTarget(id = "8.8.8.8", provider = "public", ip = "8.8.8.8")
            val localTarget = TcpTarget(id = "192.168.50.2", provider = "local", ip = "192.168.50.2")
            val stores = FakeDiagnosticsHistoryStores().apply { seedDefaultProfile(json) }
            stores.profilesState.value =
                listOf(
                    stores.profilesState.value.single().copy(
                        requestJson =
                            diagnosticsProfileRequestJson(
                                json = json,
                                profileId = "default",
                                displayName = "Mixed TCP targets",
                                targets = DiagnosticsProfileTargets(tcpTargets = listOf(publicTarget, localTarget)),
                            ),
                    ),
                )
            val bridgeFactory =
                FakeNetworkDiagnosticsBridgeFactory(json).apply {
                    bridge.autoCompleteOnStart = false
                }
            val services =
                createDiagnosticsServices(
                    context = context,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = FakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = FakeDiagnosticsContextProvider(),
                    networkDiagnosticsBridgeFactory = bridgeFactory,
                    runtimeCoordinator = FakeDiagnosticsRuntimeCoordinator(),
                    serviceStateStore = FakeServiceStateStore(),
                    scope = backgroundScope,
                    controllerScope = this,
                    json = json,
                )

            val sessionId = services.scanController.startScan(ScanPathMode.RAW_PATH).startedSessionId()
            bridgeFactory.bridge.enqueueReport(
                ScanReport(
                    sessionId = sessionId,
                    profileId = "default",
                    pathMode = ScanPathMode.RAW_PATH,
                    startedAt = 10L,
                    finishedAt = 20L,
                    summary = "Public target partial result",
                    results = listOf(ProbeResult("tcp_connect", publicTarget.id, "success")),
                ),
            )

            services.scanController.cancelActiveScan()

            val report =
                json.decodeEngineScanReportWire(
                    requireNotNull(stores.getScanSession(sessionId)?.reportJson),
                )
            assertEquals(ScanCompletionKind.PARTIAL_RESULTS, report.completionKind)
            assertEquals("success", report.results.single { it.target == publicTarget.id }.outcome)
            assertEquals("capability_skipped", report.results.single { it.target == localTarget.id }.outcome)
        }

    @Test
    fun `partial report JSON adds deferred LAN result before persistence`() =
        runTest {
            val json = diagnosticsTestJson()
            val deferredTarget = "192.168.50.2"
            val prepared =
                preparedDiagnosticsScan("partial-json", defaultDiagnosticsAppSettings()).copy(
                    localNetworkDeferrals =
                        listOf(ProbeResult("tcp_connect", deferredTarget, "capability_skipped")),
                )
            val rawReport =
                json.encodeToString(
                    EngineScanReportWire.serializer(),
                    ScanReport(
                        sessionId = prepared.sessionId,
                        profileId = "default",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 20L,
                        summary = "Partial",
                    ).toEngineScanReportWire(),
                )

            val report = json.decodeEngineScanReportWire(rawReport.withLocalNetworkDeferrals(prepared, json))

            assertEquals(ScanCompletionKind.PARTIAL_RESULTS, report.completionKind)
            assertEquals("capability_skipped", report.results.single { it.target == deferredTarget }.outcome)
        }

    @Test
    fun `in path scan preserves inner LAN target when owned proxy uses loopback`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            val request =
                EngineScanRequestWire(
                    profileId = "inner-lan",
                    displayName = "LAN target through owned proxy",
                    pathMode = ScanPathMode.IN_PATH,
                    proxyHost = "127.0.0.1",
                    proxyPort = 1080,
                    tcpTargets =
                        listOf(TcpTarget(id = "inner-lan", provider = "local", ip = "192.168.50.2")),
                )

            val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

            assertEquals(request, admission.request)
            assertEquals(emptyList<ProbeResult>(), admission.deferred)
        }

    @Test
    fun `raw scan defers denied LAN target while retaining public TCP target`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(context).denyPermissions(LocalNetworkPermission)
            val publicTarget = TcpTarget(id = "8.8.8.8", provider = "public", ip = "8.8.8.8")
            val localTarget = TcpTarget(id = "192.168.50.2", provider = "local", ip = "192.168.50.2")
            val request =
                EngineScanRequestWire(
                    profileId = "mixed-tcp",
                    displayName = "Mixed TCP targets",
                    pathMode = ScanPathMode.RAW_PATH,
                    tcpTargets = listOf(publicTarget, localTarget),
                )

            val admission = AndroidLocalNetworkAccess(context).prepareScanEndpoints(request)

            assertEquals(request.copy(tcpTargets = listOf(publicTarget)), admission.request)
            val deferred = admission.deferred.single()
            assertEquals(localTarget.id, deferred.target)
            assertEquals("capability_skipped", deferred.outcome)
            val details = deferred.details.associate { it.key to it.value }
            assertEquals(LocalNetworkPermission, details["permission"])
            assertEquals("local_network_permission_required", details["reason"])
            assertEquals(
                DiagnosticsOutcomeBucket.Inconclusive,
                DiagnosticsOutcomeTaxonomy
                    .classifyProbeOutcome(
                        probeType = deferred.probeType,
                        pathMode = request.pathMode,
                        outcome = deferred.outcome,
                    ).bucket,
            )
        }

    private fun localProbeFamilyRequests(
        localIp: String,
        base: EngineScanRequestWire,
    ): List<Pair<EngineProbeTaskFamily, EngineScanRequestWire>> =
        listOf(
            EngineProbeTaskFamily.HTTP3 to base.copy(http3Probe = Http3ProbeConfig(host = localIp)),
            EngineProbeTaskFamily.PMTU to base.copy(pmtuProbe = PmtuProbeConfig(host = localIp)),
            EngineProbeTaskFamily.PMTU to base.copy(pmtuProbe = PmtuProbeConfig(connectIpv4 = localIp)),
            EngineProbeTaskFamily.PMTU to base.copy(pmtuProbe = PmtuProbeConfig(connectIpv6 = "fd00::1")),
            EngineProbeTaskFamily.HTTP3 to
                base.copy(http3Probe = Http3ProbeConfig(host = localIp, connectIp = "192.168.50.3")),
            EngineProbeTaskFamily.TLS_HOP_COMPARISON to
                base.copy(tlsHopComparison = TlsHopComparisonConfig("8.8.8.8", "a.example", "b.example", localIp)),
            EngineProbeTaskFamily.TLS_HOP_COMPARISON to
                base.copy(tlsHopComparison = TlsHopComparisonConfig(localIp, "a.example", "b.example", "8.8.8.8")),
            EngineProbeTaskFamily.QUIC to base.copy(quicTargets = listOf(QuicTarget(host = localIp))),
            EngineProbeTaskFamily.DNS to
                base.copy(
                    dnsTargets = listOf(DnsTarget(domain = localIp, udpServer = localIp)),
                ),
            EngineProbeTaskFamily.SERVICE to
                base.copy(
                    serviceTargets = listOf(ServiceTarget(localIp, "service", tcpEndpointIp = localIp)),
                ),
            EngineProbeTaskFamily.CIRCUMVENTION to
                base.copy(
                    circumventionTargets = listOf(CircumventionTarget(localIp, "tool", handshakeIp = localIp)),
                ),
            EngineProbeTaskFamily.THROUGHPUT to
                base.copy(
                    throughputTargets = listOf(ThroughputTarget(localIp, "download", "https://$localIp/data")),
                ),
            EngineProbeTaskFamily.TELEGRAM to
                base.copy(
                    telegramTarget = TelegramTarget(mediaUrl = "https://8.8.4.4/media", uploadIp = localIp),
                ),
            EngineProbeTaskFamily.TELEGRAM to
                base.copy(
                    telegramTarget =
                        TelegramTarget(mediaUrl = "https://[fd00::1]:8443?image=1", uploadIp = "8.8.4.4"),
                ),
        )
}
