package com.poyka.ripdpi.diagnostics.application

import com.poyka.ripdpi.data.DiagnosticsInPathRouteLease
import com.poyka.ripdpi.data.DiagnosticsProxyCredentials
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.diagnostics.BlockcheckVerification
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.application.planning.ActiveProbeSafetyPolicy
import com.poyka.ripdpi.diagnostics.application.planning.DefaultDiagnosticsPlanner
import com.poyka.ripdpi.diagnostics.application.planning.DefaultEngineRequestEncoder
import com.poyka.ripdpi.diagnostics.application.planning.DiagnosticsIntentResolver
import com.poyka.ripdpi.diagnostics.application.planning.DiagnosticsTargetOptimizer
import com.poyka.ripdpi.diagnostics.application.planning.ScanContextCollector
import com.poyka.ripdpi.diagnostics.application.planning.strategyProbeIntent
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskFamily
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.domain.PreparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.TestContext
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.evidence.transfer.EchTransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedTransferComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadProfileId
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.RouteProbeConfig
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.TcpTarget
import com.poyka.ripdpi.diagnostics.model.probe.DownloadVerification
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixProfileId
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonProfileId
import com.poyka.ripdpi.diagnostics.model.strategy.strategyProbeContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticsEndpointScanRequestFactoryTest {
    private val json = diagnosticsTestJson()

    private val route =
        DiagnosticsInPathRouteLease("runtime", 1L, 1L, "127.0.0.1", 1080, DiagnosticsProxyCredentials("probe", "test"))

    @Test
    fun `blockcheck rejects route loss replacement or network mismatch`() {
        val verification = BlockcheckVerification(listOf("a.example"), "network", route)
        assertEquals(true, verification.matches("network", route))
        assertEquals(false, verification.matches("other", route))
        assertEquals(false, verification.matches("network", null))
        assertEquals(false, verification.matches("network", route.copy(runtimeId = "another")))
        assertEquals(false, verification.matches("network", route.copy(routeGeneration = 2L)))
        assertEquals(false, verification.matches("network", route.copy(issuedRevision = 2L)))
    }

    @Test
    fun `blockcheck sends only original web targets and suppresses public IP lookup`() =
        runTest {
            val metadata = FakeNetworkMetadataProvider()
            val hosts = listOf("a.example", "b.example")
            val template =
                endpointTemplate("default").copy(
                    domainTargets = listOf(DomainTarget("unrelated.example")),
                    dnsTargets = listOf(DnsTarget("dns.example")),
                    tcpTargets = listOf(TcpTarget("tcp", "tcp", "192.0.2.1")),
                    whitelistSni = listOf("whitelist.example"),
                    routeProbe = RouteProbeConfig(),
                )
            val prepared =
                prepareRequest(
                    template,
                    DiagnosticsScanTargetOverrides(
                        blockcheckVerification = BlockcheckVerification(hosts, "network", route),
                    ),
                    ScanPathMode.IN_PATH,
                    metadata,
                )
            val wire = json.decodeFromString(EngineScanRequestWire.serializer(), prepared.requestJson)
            assertEquals(ScanPathMode.IN_PATH, wire.pathMode)
            assertEquals(hosts, wire.domainTargets.map { it.host })
            assertEquals(
                hosts.map { EngineProbeTaskFamily.WEB to it },
                wire.probeTasks.map { it.family to it.targetId },
            )
            assertEquals(emptyList<String>(), wire.whitelistSni)
            assertEquals(0, wire.dnsTargets.size + wire.tcpTargets.size + wire.quicTargets.size)
            assertEquals(0, wire.throughputTargets.size + wire.circumventionTargets.size + wire.serviceTargets.size)
            assertNull(wire.routeProbe)
            assertNull(wire.telegramTarget)
            assertNull(wire.strategyProbe)
            assertEquals(listOf(false), metadata.publicIpRequests)
            assertEquals(false, prepared.includePublicIpInSnapshots)
        }

    @Test
    fun `tls hop starts from the empty catalog template with the user endpoint`() =
        runTest {
            val config = TlsHopComparisonConfig("www.cloudflare.com", "www.cloudflare.com", "example.com")

            val intent =
                prepareEndpointScan(
                    template =
                        endpointTemplate(TlsHopComparisonProfileId).copy(tlsHopComparison = TlsHopComparisonConfig()),
                    overrides = DiagnosticsScanTargetOverrides(tlsHopComparison = config),
                )

            assertEquals(config, intent.tlsHopComparison)
        }

    @Test
    fun `quic version matrix starts from the empty catalog template with the user endpoint`() =
        runTest {
            val config =
                QuicVersionMatrixConfig(host = "www.cloudflare.com", controlSni = "a.example", testSni = "b.example")

            val intent =
                prepareEndpointScan(
                    template =
                        endpointTemplate(
                            QuicVersionMatrixProfileId,
                        ).copy(quicVersionMatrix = QuicVersionMatrixConfig()),
                    overrides = DiagnosticsScanTargetOverrides(quicVersionMatrix = config),
                )

            assertEquals(config, intent.quicVersionMatrix)
        }

    @Test
    fun `verified transfer endpoints are bound before the empty catalog template is validated`() =
        runTest {
            val upload = VerifiedUploadInput("https://control.example/receipt", "128")
            val uploadIntent =
                prepareEndpointScan(
                    template = endpointTemplate(VerifiedUploadProfileId),
                    overrides = DiagnosticsScanTargetOverrides(verifiedUpload = upload),
                )
            val uploadTarget = uploadIntent.throughputTargets.single()
            assertEquals(upload.url, uploadTarget.url)
            assertEquals(128, uploadTarget.uploadBodyBytes)
            assertNull(uploadIntent.routeProbe)

            val download = VerifiedDownloadInput("https://control.example/body", "128", "a".repeat(64))
            val downloadIntent =
                prepareEndpointScan(
                    template = endpointTemplate(VerifiedDownloadProfileId),
                    overrides = DiagnosticsScanTargetOverrides(verifiedDownload = download),
                )
            val downloadTarget = downloadIntent.throughputTargets.single()
            assertEquals(download.url, downloadTarget.url)
            assertEquals(DownloadVerification(128, "a".repeat(64)), downloadTarget.verification)
            assertNull(downloadIntent.routeProbe)
        }

    @Test
    fun `ECH comparison binds the manual endpoint before the catalog template is validated`() =
        runTest {
            val input =
                VerifiedTransferComparisonInput("https://control.example/body", "2001:db8::7", "128", "a".repeat(64))
            val intent =
                prepareEndpointScan(
                    template = endpointTemplate(EchTransferComparisonProfileId),
                    overrides = DiagnosticsScanTargetOverrides(echComparison = input),
                )
            val target = intent.throughputTargets.single()
            assertEquals(input.url, target.url)
            assertEquals(DownloadVerification(128, input.sha256, input.connectIp), target.verification)
            assertNull(intent.routeProbe)
        }

    @Test
    fun `HTTP3 comparison binds the manual endpoint before the catalog template is validated`() =
        runTest {
            val input =
                VerifiedTransferComparisonInput("https://fixture.example:4443/body", "192.0.2.7", "128", "a".repeat(64))
            val intent =
                prepareEndpointScan(
                    template = endpointTemplate(Http3TransferComparisonProfileId).copy(quicTargets = emptyList()),
                    overrides = DiagnosticsScanTargetOverrides(http3Comparison = input),
                )
            val target = intent.throughputTargets.single()
            assertEquals(Http3TransferComparisonProfileId, target.id)
            assertEquals(input.url, target.url)
            assertEquals(input.connectIp, target.connectIp)
            assertEquals(DownloadVerification(128, input.sha256), target.verification)
            assertNull(intent.routeProbe)
        }

    @Test
    fun `volume comparison binds both manual endpoints before validating the empty catalog template`() =
        runTest {
            val input =
                TransferVolumeComparisonInput(
                    connectIp = "192.0.2.7",
                    short = VerifiedDownloadInput("https://fixture.example:4443/short", "128", "a".repeat(64)),
                    long = VerifiedDownloadInput("https://fixture.example:4443/long", "256", "b".repeat(64)),
                )
            val intent =
                prepareEndpointScan(
                    template = endpointTemplate(TransferVolumeComparisonProfileId).copy(quicTargets = emptyList()),
                    overrides = DiagnosticsScanTargetOverrides(volumeComparison = input),
                )
            assertEquals(listOf(input.short.url, input.long.url), intent.throughputTargets.map { it.url })
            assertEquals(listOf(input.connectIp, input.connectIp), intent.throughputTargets.map { it.connectIp })
            assertNull(intent.routeProbe)
        }

    private fun endpointTemplate(profileId: String): DiagnosticsIntent =
        strategyProbeIntent(settings = defaultDiagnosticsAppSettings(), baseProxyConfigJson = null).copy(
            profileId = profileId,
            kind = ScanKind.CONNECTIVITY,
            strategyProbe = null,
            domainTargets = emptyList(),
        )

    private suspend fun prepareEndpointScan(
        template: DiagnosticsIntent,
        overrides: DiagnosticsScanTargetOverrides,
    ): DiagnosticsIntent =
        prepareRequest(template, overrides, ScanPathMode.RAW_PATH, FakeNetworkMetadataProvider()).intent

    private suspend fun prepareRequest(
        template: DiagnosticsIntent,
        overrides: DiagnosticsScanTargetOverrides,
        mode: ScanPathMode,
        metadata: FakeNetworkMetadataProvider,
    ): PreparedDiagnosticsScan {
        val settings = defaultDiagnosticsAppSettings()
        val factory =
            DiagnosticsScanRequestFactory(
                networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
                networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                context = TestContext(),
                networkMetadataProvider = metadata,
                intentResolver =
                    object : DiagnosticsIntentResolver {
                        override suspend fun resolve(
                            profileId: String,
                            pathMode: ScanPathMode,
                        ): DiagnosticsIntent = template
                    },
                scanContextCollector =
                    object : ScanContextCollector {
                        override suspend fun collect(intent: DiagnosticsIntent): ScanContext =
                            strategyProbeContext(settings = settings, preferredDnsPath = null).copy(pathMode = mode)
                    },
                diagnosticsPlanner = DefaultDiagnosticsPlanner(),
                engineRequestEncoder = DefaultEngineRequestEncoder(),
                activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
                targetOptimizer = DiagnosticsTargetOptimizer(),
                json = json,
            )
        return factory
            .prepareScan(
                profile =
                    DiagnosticProfileEntity(
                        id = template.profileId,
                        name = template.profileId,
                        source = "test",
                        version = 1,
                        requestJson = "{}",
                        updatedAt = 1L,
                    ),
                settings = settings,
                pathMode = mode,
                scanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
                exposeProgress = false,
                registerActiveBridge = false,
                targetOverrides = overrides,
            )
    }
}
