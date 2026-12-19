package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.runtime.evidence.NoopStartupJournal
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopDeveloperAnalyticsSource
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeLogcatSnapshotCollector
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.TestContext
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.networkSnapshotModelForTest
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.FileLogWriter
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.LogcatSnapshotCollector
import com.poyka.ripdpi.diagnostics.export.DefaultDiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveBuildInfoProvider
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveBuildProvenance
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveClock
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveFileStore
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveFormat
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveIdGenerator
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveManifest
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveNativeLibraryProvenance
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveProvenancePayload
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveReason
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRedactor
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRenderer
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveSessionSelectionStatus
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveZipWriter
import com.poyka.ripdpi.diagnostics.export.archive.DiagnosticsArchiveSessionSelector
import com.poyka.ripdpi.diagnostics.export.archive.DiagnosticsArchiveSourceLoader
import com.poyka.ripdpi.diagnostics.export.prepared.preparedExportManagerForTest
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsSource
import com.poyka.ripdpi.diagnostics.export.redaction.ReplayArchiveEntryBuilder
import com.poyka.ripdpi.diagnostics.export.redaction.ReplayArchiveRedactor
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsSummaryProjector
import com.poyka.ripdpi.diagnostics.strategy.replay.ReplayResultStore
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

internal suspend fun seedSingleSessionStoreForArchiveTest(
    stores: FakeDiagnosticsHistoryStores,
    session: ScanSessionEntity,
    json: Json,
) {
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
                capturedAt = 21L,
            ),
        )
    stores.contextsState.value =
        listOf(
            DiagnosticContextEntity(
                id = "ctx-1",
                sessionId = session.id,
                contextKind = "post_scan",
                payloadJson =
                    json.encodeToString(
                        DiagnosticContextModel.serializer(),
                        FakeDiagnosticsContextProvider().captureContextForTest(),
                    ),
                capturedAt = 22L,
            ),
        )
    stores.nativeEventsState.value =
        listOf(
            NativeSessionEventEntity(
                id = "event-1",
                sessionId = session.id,
                source = "proxy",
                level = "warn",
                message = "fallback",
                createdAt = 23L,
            ),
        )
}

internal fun assertSingleSessionArchiveContentsForTest(
    zip: ZipFile,
    sessionId: String,
    json: Json,
) {
    val manifest =
        json.decodeFromString(
            DiagnosticsArchiveManifest.serializer(),
            zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText(),
        )
    val provenance =
        json.decodeFromString(
            DiagnosticsArchiveProvenancePayload.serializer(),
            zip.getInputStream(zip.getEntry("archive-provenance.json")).bufferedReader().readText(),
        )
    assertEquals(DiagnosticsArchiveReason.SHARE_ARCHIVE, manifest.archiveReason)
    assertEquals(sessionId, manifest.requestedSessionId)
    assertEquals(sessionId, manifest.selectedSessionId)
    assertEquals(
        DiagnosticsArchiveSessionSelectionStatus.REQUESTED_SESSION,
        provenance.sessionSelectionStatus,
    )
    assertEquals(DiagnosticsArchiveFormat.includedFiles(logcatIncluded = false), manifest.includedFiles)
    assertEquals(
        manifest.includedFiles,
        zip
            .entries()
            .asSequence()
            .map { it.name }
            .toList(),
    )
    assertNull(zip.getEntry("logcat.txt"))
}

internal fun createArchiveExporterForTest(
    stores: FakeDiagnosticsHistoryStores,
    context: TestContext,
    rootModeEnabled: Boolean,
    compositeRunService: DiagnosticsHomeCompositeRunService,
    json: Json,
    logcatSnapshotCollector: LogcatSnapshotCollector = FakeLogcatSnapshotCollector(snapshot = null),
    fileLogWriter: FileLogWriter =
        FileLogWriter(
            java.nio.file.Files
                .createTempDirectory("file-log-test")
                .toFile(),
        ),
    developerAnalyticsSource: DeveloperAnalyticsSource = NoopDeveloperAnalyticsSource,
    cleanupCaptureStorage: suspend () -> Unit = {},
    preparedManager: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsPreparedExportManager =
        preparedExportManagerForTest(context, stores, json),
): DefaultDiagnosticsArchiveExporter {
    val exportSequence = AtomicInteger()
    val appSettings =
        defaultDiagnosticsAppSettings()
            .toBuilder()
            .withPacketAuthorization(rootModeEnabled)
            .build()
    return DefaultDiagnosticsArchiveExporter(
        preparedExports = preparedManager,
        exportRecordStore = stores,
        sourceLoader =
            DiagnosticsArchiveSourceLoader(
                appSettingsRepository = FakeAppSettingsRepository(appSettings),
                scanRecordStore = stores,
                artifactReadStore = stores,
                artifactQueryStore = stores,
                archiveEventQueryStore = stores,
                bypassUsageHistoryStore = stores,
                logcatSnapshotCollector = logcatSnapshotCollector,
                fileLogWriter = fileLogWriter,
                startupJournal = NoopStartupJournal,
                buildInfoProvider = archiveTestBuildInfoProvider(),
                diagnosticsHomeCompositeRunService = { compositeRunService },
                replayResultStore = ReplayResultStore(),
                json = json,
            ),
        sessionSelector = DiagnosticsArchiveSessionSelector(DiagnosticsArchiveRedactor(json), json),
        renderer =
            DiagnosticsArchiveRenderer(
                DiagnosticsArchiveRedactor(json),
                DiagnosticsSummaryProjector(),
                ReplayArchiveEntryBuilder(
                    ReplayArchiveRedactor(),
                    DiagnosticsArchiveClock { System.currentTimeMillis() },
                    json,
                ),
                json,
                serviceStateStore = FakeServiceStateStore(),
            ),
        fileStore =
            DiagnosticsArchiveFileStore(
                cacheDir = context.cacheDir,
                cleanupCaptureStorage = cleanupCaptureStorage,
                clock = DiagnosticsArchiveClock { 1_700_000_000_000L },
            ),
        zipWriter = DiagnosticsArchiveZipWriter(),
        idGenerator = DiagnosticsArchiveIdGenerator { "export-${exportSequence.incrementAndGet()}" },
        developerAnalyticsSource = developerAnalyticsSource,
    )
}

private fun archiveTestBuildInfoProvider(): DiagnosticsArchiveBuildInfoProvider =
    object : DiagnosticsArchiveBuildInfoProvider {
        override fun buildProvenance(): DiagnosticsArchiveBuildProvenance =
            DiagnosticsArchiveBuildProvenance(
                applicationId = "com.poyka.ripdpi",
                appVersionName = "0.0.2-test",
                appVersionCode = 2L,
                buildType = "debug",
                gitCommit = "test-commit",
                nativeLibraries =
                    listOf(
                        DiagnosticsArchiveNativeLibraryProvenance(
                            name = "libripdpi.so",
                            version = "test-native",
                        ),
                        DiagnosticsArchiveNativeLibraryProvenance(
                            name = "libripdpi-tunnel.so",
                            version = "test-native",
                        ),
                    ),
            )
    }

internal fun probeResultEntityForArchiveTest(
    sessionId: String,
    target: String,
): ProbeResultEntity =
    ProbeResultEntity(
        id = UUID.randomUUID().toString(),
        sessionId = sessionId,
        probeType = "https",
        target = target,
        outcome = "ok",
        detailJson = "[]",
        createdAt = 30L,
    )

internal fun com.poyka.ripdpi.proto.AppSettings.Builder.withPacketAuthorization(
    enabled: Boolean,
): com.poyka.ripdpi.proto.AppSettings.Builder = mergeFrom(byteArrayOf(0x88.toByte(), 0x1B, if (enabled) 1 else 0))
