package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.profile.xray.XrayProviderDiagnosticsFixtures
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toEngineScanReportWire
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServerCapabilityStore
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsSession
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.evidence.context.networkSnapshotModelForTest
import com.poyka.ripdpi.diagnostics.export.DefaultDiagnosticsShareService
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveReason
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import com.poyka.ripdpi.diagnostics.model.Diagnosis
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsArchive
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.ScanTerminationReason
import com.poyka.ripdpi.diagnostics.presentation.ScanEngineErrorSummary
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class DiagnosticsDetailAndShareServicesTest {
    private val json = diagnosticsTestJson()

    @Suppress("LongMethod")
    @Test
    fun `detail loader loads session detail and approach detail from repository slices`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val capabilityStore = FakeServerCapabilityStore()
            val fingerprint = fingerprint("fp-session")
            val session =
                diagnosticsSession(
                    id = "session-1",
                    profileId = "default",
                    pathMode = ScanPathMode.RAW_PATH.name,
                    summary = "finished",
                ).copy(
                    approachProfileId = "profile-fast",
                    approachProfileName = "Profile Fast",
                    strategyId = "strategy-fast",
                    strategyLabel = "Strategy Fast",
                )
            stores.sessionsState.value = listOf(session)
            stores.replaceProbeResults(
                sessionId = session.id,
                results =
                    listOf(
                        ProbeResultEntity(
                            id = UUID.randomUUID().toString(),
                            sessionId = session.id,
                            probeType = "dns",
                            target = "blocked.example",
                            outcome = "dns_blocked",
                            detailJson = "[]",
                            createdAt = 20L,
                        ),
                    ),
            )
            stores.contextsState.value =
                listOf(
                    DiagnosticContextEntity(
                        id = "ctx-1",
                        sessionId = session.id,
                        contextKind = "post_scan",
                        payloadJson = json.encodeToString(DiagnosticContextModel.serializer(), captureContextForTest()),
                        capturedAt = 21L,
                    ),
                )
            stores.nativeEventsState.value =
                listOf(
                    NativeSessionEventEntity(
                        id = "ev-1",
                        sessionId = session.id,
                        source = "native",
                        level = "warn",
                        message = "fallback",
                        createdAt = 22L,
                        fingerprintHash = fingerprint.scopeKey(),
                    ),
                )
            capabilityStore.rememberDirectPathObservation(
                fingerprint = fingerprint,
                authority = "blocked.example",
                observation =
                    com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityObservation(
                        quicUsable = false,
                        udpUsable = false,
                    ),
                source = "diagnostics",
                recordedAt = 30L,
            )
            stores.usageSessionsState.value =
                listOf(
                    diagnosticsUsageSession(
                        id = "usage-1",
                        approachProfileId = "profile-fast",
                        approachProfileName = "Profile Fast",
                        strategyId = "strategy-fast",
                        strategyLabel = "Strategy Fast",
                    ),
                )

            val loader = DefaultDiagnosticsDetailLoader(stores, stores, stores, capabilityStore, json)
            val detail = loader.loadSessionDetail(session.id)
            val approach = loader.loadApproachDetail(BypassApproachKind.Strategy, "strategy-fast")

            assertEquals(session.id, detail.session.id)
            assertEquals(1, detail.results.size)
            assertEquals("ctx-1", detail.context?.id)
            assertEquals("ev-1", detail.events.single().id)
            assertEquals(1, detail.capabilityEvidence.size)
            assertEquals("blocked.example", detail.capabilityEvidence.single().authority)
            assertEquals("strategy-fast", approach.summary.approachId.value)
            assertEquals(1, approach.recentValidatedSessions.size)
            assertEquals(1, approach.recentUsageSessions.size)
        }

    @Test
    fun `share service builds summary and delegates archive creation`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val session = buildBlockedDnsSession()
            seedShareServiceStores(stores, session)
            val expectedArchive =
                DiagnosticsArchive(
                    fileName = "diagnostics.zip",
                    absolutePath = "/tmp/diagnostics.zip",
                    sessionId = session.id,
                    createdAt = 42L,
                    scope = "hybrid",
                    schemaVersion = 4,
                    privacyMode = "split_output",
                )
            val archiveExporter = RecordingDiagnosticsArchiveExporter(expectedArchive)
            val providerState =
                FakeServiceStateStore().apply {
                    updateTelemetry(
                        ServiceTelemetrySnapshot(
                            xrayProviderSnapshot = XrayProviderDiagnosticsFixtures.healthy.snapshot,
                        ),
                    )
                }
            val shareService =
                DefaultDiagnosticsShareService(
                    stores,
                    stores,
                    stores,
                    archiveExporter,
                    json,
                    serviceStateStore = providerState,
                )

            val summary = shareService.buildShareSummary(session.id)
            val archive =
                shareService.createArchive(
                    DiagnosticsArchiveRequest(
                        requestedSessionId = session.id,
                        reason = DiagnosticsArchiveReason.SHARE_ARCHIVE,
                        requestedAt = 123L,
                    ),
                )

            assertTrue(summary.body.contains("Current provider at export time"))
            assertTrue(summary.body.contains("readiness: OutboundHealthy"))
            assertFalse(summary.body.contains("profile: "))
            assertTrue(summary.title.startsWith("RIPDPI diagnostics"))
            assertTrue(summary.body.contains("summary=Blocked DNS"))
            assertTrue(summary.body.contains("dns:redacted=dns_blocked"))
            assertFalse(summary.body.contains("blocked.example"))
            assertTrue(summary.body.contains("classifierVersion=ru_ooni_v1"))
            assertTrue(summary.body.contains("Diagnoses:"))
            assertTrue(summary.body.contains("dns_tampering=DNS answers were substituted"))
            assertTrue(summary.body.contains("pack.ru-independent-media=1"))
            assertEquals("Path", summary.compactMetrics.first().label)
            assertSame(expectedArchive, archive)
            assertEquals(session.id, archiveExporter.requestedRequest?.requestedSessionId)
            assertEquals(DiagnosticsArchiveReason.SHARE_ARCHIVE, archiveExporter.requestedRequest?.reason)
        }

    @Test
    fun `share summary surfaces standalone completion and termination`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val session =
                diagnosticsSession(
                    id = "session-terminated",
                    profileId = "default",
                    pathMode = ScanPathMode.RAW_PATH.name,
                    summary = "Lifecycle completed",
                ).copy(
                    reportJson =
                        json.encodeToString(
                            EngineScanReportWire.serializer(),
                            ScanReport(
                                sessionId = "session-terminated",
                                profileId = "default",
                                pathMode = ScanPathMode.RAW_PATH,
                                startedAt = 10L,
                                finishedAt = 20L,
                                summary = "Lifecycle completed",
                                completionKind = ScanCompletionKind.TERMINATED,
                                terminationReason = ScanTerminationReason.ENGINE_ERROR,
                            ).toEngineScanReportWire(),
                        ),
                )
            stores.sessionsState.value = listOf(session)
            val shareService =
                DefaultDiagnosticsShareService(
                    scanRecordStore = stores,
                    artifactReadStore = stores,
                    artifactQueryStore = stores,
                    archiveExporter = RecordingDiagnosticsArchiveExporter(unusedArchive(session.id)),
                    json = json,
                    serviceStateStore = FakeServiceStateStore(),
                )

            val summary = shareService.buildShareSummary(session.id)

            assertTrue(summary.body.contains("completionKind=TERMINATED"))
            assertTrue(summary.body.contains("terminationReason=ENGINE_ERROR"))
            assertTrue(summary.body.contains("summary=$ScanEngineErrorSummary"))
        }

    @Test
    fun `share summary renders diagnostic tls state from probe details`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val session =
                diagnosticsSession(
                    id = "session-tls",
                    profileId = "default",
                    pathMode = ScanPathMode.RAW_PATH.name,
                    summary = "TLS state",
                )
            stores.sessionsState.value = listOf(session)
            stores.replaceProbeResults(
                sessionId = session.id,
                results =
                    listOf(
                        ProbeResultEntity(
                            id = "probe-tls",
                            sessionId = session.id,
                            probeType = "domain_reachability",
                            target = "blocked.example",
                            outcome = "tls_ok",
                            detailJson =
                                json.encodeToString(
                                    ListSerializer(ProbeDetail.serializer()),
                                    listOf(
                                        ProbeDetail("diagnosticTlsProfile", "chrome_stable"),
                                        ProbeDetail("diagnosticTlsMode", "Android template fallback"),
                                        ProbeDetail(
                                            "diagnosticTlsFallbackReason",
                                            "android_okhttp_fingerprint_template",
                                        ),
                                    ),
                                ),
                            createdAt = 20L,
                        ),
                    ),
            )
            val shareService =
                DefaultDiagnosticsShareService(
                    scanRecordStore = stores,
                    artifactReadStore = stores,
                    artifactQueryStore = stores,
                    archiveExporter = RecordingDiagnosticsArchiveExporter(unusedArchive(session.id)),
                    json = json,
                    serviceStateStore = FakeServiceStateStore(),
                )

            val summary = shareService.buildShareSummary(session.id)

            assertFalse(summary.body.contains("blocked.example"))
            assertTrue(summary.body.contains("domain_reachability:redacted:tlsProfile=chrome_stable"))
            assertTrue(summary.body.contains("domain_reachability:redacted:tlsMode=Android template fallback"))
            assertTrue(
                summary.body.contains(
                    "domain_reachability:redacted:tlsFallbackReason=android_okhttp_fingerprint_template",
                ),
            )
        }

    private fun buildBlockedDnsSession() =
        diagnosticsSession(
            id = "session-1",
            profileId = "default",
            pathMode = ScanPathMode.IN_PATH.name,
            summary = "Blocked DNS",
        ).copy(
            reportJson =
                json.encodeToString(
                    EngineScanReportWire.serializer(),
                    ScanReport(
                        sessionId = "session-1",
                        profileId = "default",
                        pathMode = ScanPathMode.IN_PATH,
                        startedAt = 10L,
                        finishedAt = 15L,
                        summary = "Blocked DNS",
                        results = emptyList(),
                        diagnoses =
                            listOf(
                                Diagnosis(
                                    code = "dns_tampering",
                                    summary = "DNS answers were substituted",
                                    target = "blocked.example",
                                ),
                            ),
                        classifierVersion = "ru_ooni_v1",
                        packVersions = mapOf("ru-independent-media" to 1),
                    ).toEngineScanReportWire(),
                ),
        )

    private fun fingerprint(scopeKey: String) =
        com.poyka.ripdpi.data.network.NetworkFingerprint(
            transport = "wifi",
            networkValidated = true,
            captivePortalDetected = false,
            privateDnsMode = "system",
            dnsServers = emptyList(),
            wifi =
                com.poyka.ripdpi.data.network
                    .WifiNetworkIdentityTuple(ssid = scopeKey),
        )

    private suspend fun seedShareServiceStores(
        stores: FakeDiagnosticsHistoryStores,
        session: com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity,
    ) {
        stores.sessionsState.value = listOf(session)
        stores.replaceProbeResults(
            sessionId = session.id,
            results =
                listOf(
                    ProbeResultEntity(
                        id = "probe-1",
                        sessionId = session.id,
                        probeType = "dns",
                        target = "blocked.example",
                        outcome = "dns_blocked",
                        detailJson = "[]",
                        createdAt = 20L,
                    ),
                ),
        )
        stores.snapshotsState.value =
            listOf(
                NetworkSnapshotEntity(
                    id = "snap-1",
                    sessionId = session.id,
                    snapshotKind = "post_scan",
                    payloadJson =
                        json.encodeToString(
                            NetworkSnapshotModel.serializer(),
                            networkSnapshotModelForTest(),
                        ),
                    capturedAt = 20L,
                ),
            )
        stores.contextsState.value =
            listOf(
                DiagnosticContextEntity(
                    id = "ctx-1",
                    sessionId = session.id,
                    contextKind = "post_scan",
                    payloadJson = json.encodeToString(DiagnosticContextModel.serializer(), captureContextForTest()),
                    capturedAt = 21L,
                ),
            )
        stores.telemetryState.value =
            listOf(
                TelemetrySampleEntity(
                    id = "telemetry-1",
                    sessionId = session.id,
                    activeMode = "VPN",
                    connectionState = "Running",
                    networkType = "wifi",
                    publicIp = "198.51.100.8",
                    txPackets = 1L,
                    txBytes = 64L,
                    rxPackets = 2L,
                    rxBytes = 128L,
                    createdAt = 22L,
                ),
            )
        stores.nativeEventsState.value =
            listOf(
                NativeSessionEventEntity(
                    id = "warn-1",
                    sessionId = session.id,
                    source = "dns",
                    level = "warn",
                    message = "substitution",
                    createdAt = 23L,
                ),
            )
    }

    @Test
    fun `share summary stays scoped to the requested session`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val selectedSession =
                diagnosticsSession(
                    id = "session-1",
                    profileId = "default",
                    pathMode = ScanPathMode.RAW_PATH.name,
                    summary = "Selected session",
                )
            val newerSession =
                diagnosticsSession(
                    id = "session-2",
                    profileId = "default",
                    pathMode = ScanPathMode.IN_PATH.name,
                    summary = "Newer session",
                )
            seedScopedSessionStores(stores, selectedSession, newerSession)
            val shareService =
                DefaultDiagnosticsShareService(
                    scanRecordStore = stores,
                    artifactReadStore = stores,
                    artifactQueryStore = stores,
                    archiveExporter = RecordingDiagnosticsArchiveExporter(unusedArchive(selectedSession.id)),
                    json = json,
                    serviceStateStore = FakeServiceStateStore(),
                )

            val summary = shareService.buildShareSummary(selectedSession.id)

            assertTrue(summary.body.contains("session=${selectedSession.id}"))
            assertTrue(summary.body.contains("txBytes=64"))
            assertFalse(summary.body.contains("txBytes=999"))
            assertFalse(summary.body.contains("private-network-correlation"))
            assertFalse(summary.body.contains("resolver.example"))
            assertFalse(summary.body.contains("fictitious-credential"))
            assertTrue(summary.body.contains("dns: selected warning"))
            assertFalse(summary.body.contains("proxy: newer warning"))
        }

    @Test
    fun `share summary does not borrow artifacts when selected session has none`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val selectedSession =
                diagnosticsSession(
                    id = "session-empty",
                    profileId = "default",
                    pathMode = ScanPathMode.RAW_PATH.name,
                    summary = "No artifacts",
                )
            val newerSession =
                diagnosticsSession(
                    id = "session-newer",
                    profileId = "default",
                    pathMode = ScanPathMode.IN_PATH.name,
                    summary = "Newer session",
                )
            seedScopedSessionStores(stores, newerSession, selectedSession)
            stores.telemetryState.value = stores.telemetryState.value.filter { it.sessionId == newerSession.id }
            val shareService =
                DefaultDiagnosticsShareService(
                    scanRecordStore = stores,
                    artifactReadStore = stores,
                    artifactQueryStore = stores,
                    archiveExporter = RecordingDiagnosticsArchiveExporter(unusedArchive(selectedSession.id)),
                    json = json,
                    serviceStateStore = FakeServiceStateStore(),
                )

            val summary = shareService.buildShareSummary(selectedSession.id)

            assertTrue(summary.body.contains("session=${selectedSession.id}"))
            assertFalse(summary.body.contains("Environment:"))
            assertFalse(summary.body.contains("Telemetry:"))
            assertTrue(summary.compactMetrics.none { it.label in setOf("Transport", "Mode", "App", "TX", "RX") })
        }

    private suspend fun seedScopedSessionStores(
        stores: FakeDiagnosticsHistoryStores,
        selectedSession: com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity,
        newerSession: com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity,
    ) {
        stores.sessionsState.value = listOf(newerSession, selectedSession)
        stores.replaceProbeResults(
            sessionId = selectedSession.id,
            results =
                listOf(
                    ProbeResultEntity(
                        id = "probe-1",
                        sessionId = selectedSession.id,
                        probeType = "dns",
                        target = "blocked.example",
                        outcome = "dns_blocked",
                        detailJson = "[]",
                        createdAt = 20L,
                    ),
                ),
        )
        stores.snapshotsState.value =
            listOf(
                NetworkSnapshotEntity(
                    id = "snap-1",
                    sessionId = selectedSession.id,
                    snapshotKind = "post_scan",
                    payloadJson =
                        json.encodeToString(
                            NetworkSnapshotModel.serializer(),
                            networkSnapshotModelForTest(),
                        ),
                    capturedAt = 20L,
                ),
            )
        stores.contextsState.value =
            listOf(
                DiagnosticContextEntity(
                    id = "ctx-1",
                    sessionId = selectedSession.id,
                    contextKind = "post_scan",
                    payloadJson = json.encodeToString(DiagnosticContextModel.serializer(), captureContextForTest()),
                    capturedAt = 21L,
                ),
            )
        seedTelemetryAndEvents(stores, selectedSession.id, newerSession.id)
    }

    private fun seedTelemetryAndEvents(
        stores: FakeDiagnosticsHistoryStores,
        selectedSessionId: String,
        newerSessionId: String,
    ) {
        stores.telemetryState.value =
            listOf(
                telemetrySample("telemetry-new", newerSessionId, "cellular", "198.51.100.9", 9, 999, 10, 1111, 30),
                telemetrySample(
                    "telemetry-selected",
                    selectedSessionId,
                    "wifi",
                    "198.51.100.8",
                    1,
                    64,
                    2,
                    128,
                    22,
                ).copy(
                    telemetryNetworkFingerprintHash = "private-network-correlation",
                    resolverEndpoint = "https://resolver.example/dns-query?token=fictitious-credential",
                ),
            )
        stores.nativeEventsState.value =
            listOf(
                NativeSessionEventEntity(
                    id = "warn-new",
                    sessionId = newerSessionId,
                    source = "proxy",
                    level = "warn",
                    message = "newer warning",
                    createdAt = 31L,
                ),
                NativeSessionEventEntity(
                    id = "warn-selected",
                    sessionId = selectedSessionId,
                    source = "dns",
                    level = "warn",
                    message = "selected warning",
                    createdAt = 23L,
                ),
            )
    }

    private fun telemetrySample(
        id: String,
        sessionId: String,
        networkType: String,
        publicIp: String,
        txPackets: Long,
        txBytes: Long,
        rxPackets: Long,
        rxBytes: Long,
        createdAt: Long,
    ) = TelemetrySampleEntity(
        id = id,
        sessionId = sessionId,
        activeMode = "VPN",
        connectionState = "Running",
        networkType = networkType,
        publicIp = publicIp,
        txPackets = txPackets,
        txBytes = txBytes,
        rxPackets = rxPackets,
        rxBytes = rxBytes,
        createdAt = createdAt,
    )

    @Test
    fun `share summary reports requested session as unavailable instead of falling back`() =
        runTest {
            val stores =
                FakeDiagnosticsHistoryStores().apply {
                    sessionsState.value =
                        listOf(
                            diagnosticsSession(
                                id = "session-2",
                                profileId = "default",
                                pathMode = ScanPathMode.IN_PATH.name,
                                summary = "Newest session",
                            ),
                        )
                    telemetryState.value =
                        listOf(
                            TelemetrySampleEntity(
                                id = "telemetry-new",
                                sessionId = "session-2",
                                activeMode = "VPN",
                                connectionState = "Running",
                                networkType = "cellular",
                                publicIp = "198.51.100.9",
                                txPackets = 9L,
                                txBytes = 999L,
                                rxPackets = 10L,
                                rxBytes = 1111L,
                                createdAt = 30L,
                            ),
                        )
                }
            val shareService =
                DefaultDiagnosticsShareService(
                    scanRecordStore = stores,
                    artifactReadStore = stores,
                    artifactQueryStore = stores,
                    archiveExporter = RecordingDiagnosticsArchiveExporter(unusedArchive("session-2")),
                    json = json,
                    serviceStateStore = FakeServiceStateStore(),
                )

            val summary = shareService.buildShareSummary("missing-session")

            assertEquals("RIPDPI diagnostics missing-", summary.title)
            assertTrue(summary.body.contains("session=missing-session"))
            assertTrue(summary.body.contains("status=session_unavailable"))
            assertFalse(summary.body.contains("session=session-2"))
            assertFalse(summary.body.contains("txBytes=999"))
            assertTrue(summary.compactMetrics.isEmpty())
        }
}

private class RecordingDiagnosticsArchiveExporter(
    private val archive: DiagnosticsArchive,
) : DiagnosticsArchiveExporter {
    var requestedRequest: DiagnosticsArchiveRequest? = null

    override suspend fun cleanupCache() = Unit

    override suspend fun createArchive(request: DiagnosticsArchiveRequest): DiagnosticsArchive {
        requestedRequest = request
        return archive
    }
}

private fun captureContextForTest(): DiagnosticContextModel = FakeDiagnosticsContextProvider().captureContextForTest()

private fun unusedArchive(sessionId: String?) =
    DiagnosticsArchive(
        fileName = "unused.zip",
        absolutePath = "/tmp/unused.zip",
        sessionId = sessionId,
        createdAt = 0L,
        scope = "hybrid",
        schemaVersion = 4,
        privacyMode = "split_output",
    )

private fun diagnosticsUsageSession(
    id: String,
    approachProfileId: String?,
    approachProfileName: String?,
    strategyId: String,
    strategyLabel: String,
) = com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity(
    id = id,
    startedAt = 10L,
    finishedAt = 20L,
    updatedAt = 20L,
    serviceMode = "VPN",
    approachProfileId = approachProfileId,
    approachProfileName = approachProfileName,
    strategyId = strategyId,
    strategyLabel = strategyLabel,
    strategyJson = "",
    networkType = "wifi",
    txBytes = 100L,
    rxBytes = 200L,
    totalErrors = 0L,
    routeChanges = 1L,
    restartCount = 0,
    endedReason = null,
)
