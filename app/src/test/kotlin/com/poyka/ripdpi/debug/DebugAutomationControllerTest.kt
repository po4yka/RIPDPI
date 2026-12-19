package com.poyka.ripdpi.debug

import android.content.Intent
import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.data.diagnostics.schema.ExportRecordEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactWriteStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsHistoryResetStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.AutomationDataPreset
import com.poyka.ripdpi.platform.AutomationLaunchContract
import com.poyka.ripdpi.platform.AutomationPermissionPreset
import com.poyka.ripdpi.platform.AutomationServicePreset
import com.poyka.ripdpi.platform.AutomationThemePreset
import com.poyka.ripdpi.platform.permissions.PermissionSnapshot
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.security.PinVerifier
import com.poyka.ripdpi.startup.AppStartupReadiness
import com.poyka.ripdpi.startup.AppStartupReadinessState
import com.poyka.ripdpi.startup.ReadyAppStartupReadiness
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DebugAutomationControllerTest {
    @After
    fun tearDown() {
        System.clearProperty("ripdpi.staticMotion")
    }

    @Test
    fun `prepareLaunch seeds settings preset and static motion`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val serviceStateStore = FakeServiceStateStore()
            val controller = newController(repository, serviceStateStore)

            controller.prepareLaunch(
                automationIntent(
                    disableMotion = true,
                    dataPreset = AutomationDataPreset.SettingsReady,
                    servicePreset = AutomationServicePreset.ConnectedProxy,
                    themePreset = AutomationThemePreset.Dark,
                ),
            )

            val settings = repository.snapshot()
            assertTrue(settings.onboardingComplete)
            assertFalse(settings.biometricEnabled)
            assertEquals("cloudflare", settings.dnsProviderId)
            assertEquals("dark", settings.appTheme)
            assertTrue(settings.webrtcProtectionEnabled)
            assertEquals(AppStatus.Running to Mode.Proxy, serviceStateStore.status.value)
            assertEquals("true", System.getProperty("ripdpi.staticMotion"))
        }

    @Test
    fun `permission preset overrides provider snapshot`() =
        runTest {
            val controller = newController()

            controller.prepareLaunch(
                automationIntent(
                    permissionPreset = AutomationPermissionPreset.NotificationsMissing,
                ),
            )

            val snapshot = controller.currentPermissionSnapshot(PermissionSnapshot())
            assertEquals(PermissionStatus.Granted, snapshot.vpnConsent)
            assertEquals(PermissionStatus.RequiresSystemPrompt, snapshot.notifications)
            assertEquals(PermissionStatus.Granted, snapshot.batteryOptimization)
        }

    @Test
    fun `biometric locked preset seeds the app lock gate`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val controller = newController(repository)

            controller.prepareLaunch(
                automationIntent(
                    dataPreset = AutomationDataPreset.BiometricLocked,
                ),
            )

            val settings = repository.snapshot()
            assertTrue(settings.onboardingComplete)
            assertTrue(settings.biometricEnabled)
            assertEquals("", settings.backupPin)
            assertEquals("cloudflare", settings.dnsProviderId)
            assertTrue(settings.webrtcProtectionEnabled)
        }

    @Test
    fun `biometric locked with pin preset seeds backup pin fallback`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val controller = newController(repository)

            controller.prepareLaunch(
                automationIntent(
                    dataPreset = AutomationDataPreset.BiometricLockedWithPin,
                ),
            )

            val settings = repository.snapshot()
            assertTrue(settings.onboardingComplete)
            assertTrue(settings.biometricEnabled)
            assertTrue(FakePinVerifier.verify("0000", settings.backupPin))
            assertEquals("cloudflare", settings.dnsProviderId)
        }

    @Test
    fun `diagnostics demo preset seeds runtime events for history`() =
        runTest {
            val artifactWriteStore = RecordingArtifactWriteStore()
            val controller = newController(artifactWriteStore = artifactWriteStore)

            controller.prepareLaunch(automationIntent(dataPreset = AutomationDataPreset.DiagnosticsDemo))

            assertEquals(listOf("info", "warn"), artifactWriteStore.events.map { it.level })
        }

    @Test
    fun `diagnostics report preset seeds completed report session`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val scanRecordStore = FakeDiagnosticsScanRecordStore()
            val controller =
                newController(
                    appSettingsRepository = repository,
                    scanRecordStore = scanRecordStore,
                )

            controller.prepareLaunch(
                automationIntent(
                    dataPreset = AutomationDataPreset.DiagnosticsReportDemo,
                    servicePreset = AutomationServicePreset.ConnectedVpn,
                ),
            )

            val settings = repository.snapshot()
            val session = scanRecordStore.getScanSession("automation-report-demo-session")
            assertEquals("automatic-audit", settings.diagnosticsActiveProfileId)
            assertEquals("automatic-audit", session?.profileId)
            assertEquals("completed", session?.status)
            assertNotNull(session?.reportJson)
            assertEquals(2, scanRecordStore.getProbeResults("automation-report-demo-session").size)
        }

    @Test
    fun `reset state clears diagnostics runtime history before seeding preset`() =
        runTest {
            val resetStore = FakeDiagnosticsHistoryResetStore()
            val controller = newController(historyResetStore = resetStore)

            controller.prepareLaunch(
                automationIntent(
                    dataPreset = AutomationDataPreset.CleanHome,
                ),
            )

            assertEquals(1, resetStore.clearCount)
        }

    @Test
    fun `automation keeps diagnostics and settings untouched until startup recovery succeeds`() =
        runTest {
            val resetStore = FakeDiagnosticsHistoryResetStore()
            val repository = FakeAppSettingsRepository()
            val readiness =
                object : AppStartupReadiness {
                    override val readiness = MutableStateFlow(AppStartupReadinessState.Pending)

                    override fun retryRecovery() {
                        readiness.value = AppStartupReadinessState.Pending
                    }
                }
            val controller =
                newController(
                    appSettingsRepository = repository,
                    historyResetStore = resetStore,
                    appStartupReadiness = readiness,
                )

            val preparation =
                async(start = CoroutineStart.UNDISPATCHED) {
                    controller.prepareLaunch(automationIntent(dataPreset = AutomationDataPreset.SettingsReady))
                }

            assertEquals(0, resetStore.clearCount)
            assertFalse(repository.snapshot().onboardingComplete)
            readiness.readiness.value = AppStartupReadinessState.Failed
            testScheduler.runCurrent()
            assertFalse(preparation.isCompleted)
            assertEquals(0, resetStore.clearCount)

            readiness.retryRecovery()
            readiness.readiness.value = AppStartupReadinessState.Ready
            assertTrue(preparation.await().enabled)
            assertEquals(1, resetStore.clearCount)
            assertTrue(repository.snapshot().onboardingComplete)
        }

    @Test
    fun `clean home preset keeps onboarding reachable`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val controller = newController(repository)

            controller.prepareLaunch(
                automationIntent(
                    dataPreset = AutomationDataPreset.CleanHome,
                ),
            )

            assertFalse(repository.snapshot().onboardingComplete)
        }

    @Test
    fun `fake start and stop mutate service state when preset is not live`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val controller = newController(serviceStateStore = serviceStateStore)

            controller.prepareLaunch(
                automationIntent(
                    servicePreset = AutomationServicePreset.Idle,
                ),
            )

            assertTrue(controller.interceptStart(Mode.VPN))
            assertEquals(AppStatus.Running to Mode.VPN, serviceStateStore.status.value)

            assertTrue(controller.interceptStop(Mode.VPN))
            assertEquals(AppStatus.Halted to Mode.VPN, serviceStateStore.status.value)
        }

    @Test
    fun `live service preset preserves real service state`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.Proxy)
            val controller = newController(serviceStateStore = serviceStateStore)

            controller.prepareLaunch(
                automationIntent(
                    servicePreset = AutomationServicePreset.Live,
                ),
            )

            assertEquals(AppStatus.Running to Mode.Proxy, serviceStateStore.status.value)
            assertFalse(controller.interceptStart(Mode.VPN))
            assertFalse(controller.interceptStop(Mode.Proxy))
            assertEquals(AppStatus.Running to Mode.Proxy, serviceStateStore.status.value)
        }

    private fun automationIntent(
        disableMotion: Boolean = false,
        permissionPreset: AutomationPermissionPreset = AutomationPermissionPreset.Granted,
        servicePreset: AutomationServicePreset = AutomationServicePreset.Idle,
        dataPreset: AutomationDataPreset = AutomationDataPreset.CleanHome,
        themePreset: AutomationThemePreset = AutomationThemePreset.System,
    ): Intent =
        Intent().apply {
            putExtra(AutomationLaunchContract.Enabled, true)
            putExtra(AutomationLaunchContract.ResetState, true)
            putExtra(AutomationLaunchContract.DisableMotion, disableMotion)
            putExtra(AutomationLaunchContract.PermissionPreset, permissionPreset.wireValue)
            putExtra(AutomationLaunchContract.ServicePreset, servicePreset.wireValue)
            putExtra(AutomationLaunchContract.DataPreset, dataPreset.wireValue)
            putExtra(AutomationLaunchContract.Theme, themePreset.wireValue)
        }

    private fun newController(
        appSettingsRepository: FakeAppSettingsRepository = FakeAppSettingsRepository(),
        serviceStateStore: FakeServiceStateStore = FakeServiceStateStore(),
        scanRecordStore: FakeDiagnosticsScanRecordStore = FakeDiagnosticsScanRecordStore(),
        historyResetStore: FakeDiagnosticsHistoryResetStore = FakeDiagnosticsHistoryResetStore(),
        artifactWriteStore: RecordingArtifactWriteStore = RecordingArtifactWriteStore(),
        appStartupReadiness: AppStartupReadiness = ReadyAppStartupReadiness,
    ): DebugAutomationController =
        DebugAutomationController(
            appStartupReadiness = appStartupReadiness,
            appSettingsRepository = appSettingsRepository,
            serviceStateStore = serviceStateStore,
            scanRecordStore = scanRecordStore,
            historyResetStore = historyResetStore,
            diagnosticsJson =
                Json {
                    ignoreUnknownKeys = true
                    encodeDefaults = true
                    explicitNulls = false
                },
            pinVerifier = FakePinVerifier,
            artifactWriteStore = artifactWriteStore,
        )

    private class RecordingArtifactWriteStore : DiagnosticsArtifactWriteStore {
        val events = mutableListOf<NativeSessionEventEntity>()

        override suspend fun upsertSnapshot(snapshot: NetworkSnapshotEntity) = Unit

        override suspend fun upsertContextSnapshot(snapshot: DiagnosticContextEntity) = Unit

        override suspend fun insertTelemetrySample(sample: TelemetrySampleEntity) = Unit

        override suspend fun insertNativeSessionEvents(events: List<NativeSessionEventEntity>) {
            events.forEach { insertNativeSessionEvent(it) }
        }

        override suspend fun insertNativeSessionEvent(event: NativeSessionEventEntity) {
            events += event
        }

        override suspend fun insertExportRecord(record: ExportRecordEntity) = Unit
    }

    private object FakePinVerifier : PinVerifier {
        override fun hashPin(pin: String): String = "hash:$pin"

        override fun verify(
            candidatePin: String,
            storedHash: String,
        ): Boolean = storedHash == hashPin(candidatePin)

        override fun isKeyAvailable(): Boolean = true
    }

    private class FakeDiagnosticsHistoryResetStore : DiagnosticsHistoryResetStore {
        var clearCount = 0

        override suspend fun clearRuntimeHistory() {
            clearCount += 1
        }
    }

    private class FakeDiagnosticsScanRecordStore : DiagnosticsScanRecordStore {
        private val sessions = MutableStateFlow<List<ScanSessionEntity>>(emptyList())
        private val probeResults = mutableMapOf<String, List<ProbeResultEntity>>()

        override fun observeRecentScanSessions(
            limit: Int,
            beforeTime: Long?,
            beforeId: String?,
        ): Flow<List<ScanSessionEntity>> =
            sessions.map { values ->
                values.drop(if (beforeId == null) 0 else values.indexOfFirst { it.id == beforeId } + 1).take(limit)
            }

        override fun observeLatestStrategyProbeSession(): Flow<ScanSessionEntity?> =
            sessions.map { values -> values.firstOrNull { it.reportJson?.contains("strategyProbeReport") == true } }

        override suspend fun getLatestCompletedScanSession(): ScanSessionEntity? =
            error("Archive selection is outside this fixture")

        override suspend fun getScanSession(sessionId: String): ScanSessionEntity? =
            sessions.value.firstOrNull { it.id == sessionId }

        override suspend fun getProbeResults(sessionId: String): List<ProbeResultEntity> =
            probeResults[sessionId].orEmpty()

        override suspend fun interruptRunningScans(
            summary: String,
            now: Long,
        ) {
            sessions.value.filter { it.status == "running" }.forEach { session ->
                upsertScanSession(
                    session.copy(status = "failed", summary = summary, finishedAt = session.finishedAt ?: now),
                )
            }
        }

        override suspend fun updateRunningSummary(
            sessionId: String,
            summary: String,
        ) {
            val row = getScanSession(sessionId) ?: return
            if (row.status == "running") {
                upsertScanSession(row.copy(summary = summary))
            } else if (
                row.status == "completed" && row.reportCompletionKind == "PARTIAL_RESULTS" &&
                row.reportTerminationReason == "USER_CANCELLED"
            ) {
                upsertScanSession(row.copy(status = "failed", summary = summary))
            }
        }

        override suspend fun upsertScanSession(session: ScanSessionEntity) {
            sessions.value =
                (sessions.value.filterNot { it.id == session.id } + session)
                    .sortedByDescending { it.startedAt }
        }

        override suspend fun replaceProbeResults(
            sessionId: String,
            results: List<ProbeResultEntity>,
        ) {
            probeResults[sessionId] = results
        }
    }
}
