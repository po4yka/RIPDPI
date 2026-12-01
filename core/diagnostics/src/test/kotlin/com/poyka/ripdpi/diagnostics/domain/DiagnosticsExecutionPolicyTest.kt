package com.poyka.ripdpi.diagnostics.domain

import com.poyka.ripdpi.data.diagnostics.store.DefaultNetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.application.execution.ActiveScanRegistry
import com.poyka.ripdpi.diagnostics.application.execution.DiagnosticsHomeRunLease
import com.poyka.ripdpi.diagnostics.application.execution.ManualStartAdmission
import com.poyka.ripdpi.diagnostics.application.execution.ScanAdmissionService
import com.poyka.ripdpi.diagnostics.application.planning.DefaultDiagnosticsIntentResolver
import com.poyka.ripdpi.diagnostics.application.planning.DefaultScanContextCollector
import com.poyka.ripdpi.diagnostics.contract.profile.ProbePersistencePolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileExecutionPolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.contract.profile.seedDefaultProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.ExecutionPolicy
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkDiagnosticsBridge
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DiagnosticsLegalSafety
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileIntentBucket
import com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectedException
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectionReason
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsBoundaryMapper
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsTimelineSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DiagnosticsExecutionPolicyTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `intent resolver uses explicit execution policy instead of family`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            stores.upsertProfile(
                com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity(
                    id = "profile-1",
                    name = "Policy profile",
                    source = "test",
                    version = 1,
                    requestJson =
                        json.encodeToString(
                            ProfileSpecWire.serializer(),
                            ProfileSpecWire(
                                profileId = "profile-1",
                                displayName = "Policy profile",
                                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                                executionPolicy =
                                    ProfileExecutionPolicyWire(
                                        manualOnly = true,
                                        allowBackground = false,
                                        requiresRawPath = false,
                                        probePersistencePolicy = ProbePersistencePolicyWire.ALWAYS,
                                    ),
                            ),
                        ),
                    updatedAt = 1L,
                ),
            )

            val resolver = DefaultDiagnosticsIntentResolver(stores, FakeAppSettingsRepository(), json)
            val intent = resolver.resolve("profile-1", ScanPathMode.IN_PATH)

            assertEquals(DiagnosticProfileFamily.AUTOMATIC_AUDIT, intent.family)
            assertTrue(intent.executionPolicy.manualOnly)
            assertFalse(intent.executionPolicy.allowBackground)
            assertFalse(intent.executionPolicy.requiresRawPath)
            assertEquals(ProbePersistencePolicy.ALWAYS, intent.executionPolicy.probePersistencePolicy)
        }

    @Test
    fun `profile spec requires explicit execution policy`() {
        val error =
            assertThrows(IllegalArgumentException::class.java) {
                ProfileSpecWire(
                    profileId = "automatic-probing",
                    displayName = "Automatic probing",
                    kind = ScanKind.STRATEGY_PROBE,
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                ).normalizedExecutionPolicy()
            }

        assertTrue(error.message.orEmpty().contains("executionPolicy"))
    }

    @Test
    fun `profile spec requires explicit probe persistence policy`() {
        val error =
            assertThrows(IllegalArgumentException::class.java) {
                ProfileSpecWire(
                    profileId = "custom-probe",
                    displayName = "Custom strategy probe",
                    kind = ScanKind.STRATEGY_PROBE,
                    family = DiagnosticProfileFamily.GENERAL,
                    executionPolicy =
                        ProfileExecutionPolicyWire(
                            manualOnly = false,
                            allowBackground = true,
                            requiresRawPath = true,
                        ),
                ).normalizedExecutionPolicy()
            }

        assertTrue(error.message.orEmpty().contains("probePersistencePolicy"))
    }

    @Test
    fun `normalized execution policy preserves explicit probe persistence policy`() {
        val executionPolicy =
            ProfileSpecWire(
                profileId = "custom-probe",
                displayName = "Custom strategy probe",
                kind = ScanKind.STRATEGY_PROBE,
                family = DiagnosticProfileFamily.GENERAL,
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        manualOnly = false,
                        allowBackground = true,
                        requiresRawPath = true,
                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                    ),
            ).normalizedExecutionPolicy()

        assertEquals(ProbePersistencePolicyWire.MANUAL_ONLY, executionPolicy.probePersistencePolicy)
    }

    @Test
    fun `profile projection carries explicit probe persistence policy`() {
        val projection =
            ProfileSpecWire(
                profileId = "custom-probe",
                displayName = "Custom strategy probe",
                kind = ScanKind.STRATEGY_PROBE,
                family = DiagnosticProfileFamily.GENERAL,
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        manualOnly = false,
                        allowBackground = true,
                        requiresRawPath = true,
                        probePersistencePolicy = ProbePersistencePolicyWire.ALWAYS,
                    ),
            ).toProfileProjection()

        assertEquals(ProbePersistencePolicy.ALWAYS, projection.executionPolicy.probePersistencePolicy)
    }

    @Test
    fun `scan context collector forces raw path when execution policy requires it`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val collector =
                DefaultScanContextCollector(
                    profileCatalog = stores,
                    networkFingerprintProvider =
                        object : NetworkFingerprintProvider {
                            override fun capture() = null
                        },
                    nativeNetworkSnapshotProvider =
                        object : NativeNetworkSnapshotProvider {
                            override fun capture() =
                                com.poyka.ripdpi.data.network
                                    .NativeNetworkSnapshot()
                        },
                    diagnosticsContextProvider = FakeDiagnosticsContextProvider(),
                    networkDnsPathPreferenceStore =
                        DefaultNetworkDnsPathPreferenceStore(stores, TestDiagnosticsHistoryClock()),
                    networkEdgePreferenceStore =
                        com.poyka.ripdpi.data.diagnostics.store.DefaultNetworkEdgePreferenceStore(
                            stores,
                            TestDiagnosticsHistoryClock(),
                        ),
                    serviceStateStore = FakeServiceStateStore(),
                    json = json,
                )

            val context =
                collector.collect(
                    DiagnosticsIntent(
                        profileId = "automatic-probing",
                        displayName = "Automatic probing",
                        settings = defaultDiagnosticsAppSettings(),
                        kind = ScanKind.STRATEGY_PROBE,
                        family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                        regionTag = null,
                        executionPolicy =
                            ExecutionPolicy(
                                manualOnly = false,
                                allowBackground = true,
                                requiresRawPath = true,
                                probePersistencePolicy = ProbePersistencePolicy.BACKGROUND_ONLY,
                            ),
                        packRefs = emptyList(),
                        domainTargets = emptyList(),
                        dnsTargets = emptyList(),
                        tcpTargets = emptyList(),
                        quicTargets = emptyList(),
                        serviceTargets = emptyList(),
                        circumventionTargets = emptyList(),
                        throughputTargets = emptyList(),
                        whitelistSni = emptyList(),
                        telegramTarget = null,
                        strategyProbe = null,
                        requestedPathMode = ScanPathMode.IN_PATH,
                    ),
                )

            assertEquals(ScanPathMode.RAW_PATH, context.pathMode)
        }

    @Test
    fun `automatic admission follows execution policy allowBackground`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            stores.upsertProfile(
                com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity(
                    id = "automatic-probing",
                    name = "Automatic probing",
                    source = "test",
                    version = 1,
                    requestJson =
                        json.encodeToString(
                            ProfileSpecWire.serializer(),
                            ProfileSpecWire(
                                profileId = "automatic-probing",
                                displayName = "Automatic probing",
                                kind = ScanKind.STRATEGY_PROBE,
                                executionPolicy =
                                    ProfileExecutionPolicyWire(
                                        manualOnly = true,
                                        allowBackground = false,
                                        requiresRawPath = true,
                                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                                    ),
                            ),
                        ),
                    updatedAt = 1L,
                ),
            )

            val service =
                ScanAdmissionService(
                    appSettingsRepository = FakeAppSettingsRepository(),
                    profileCatalog = stores,
                    activeScanRegistry =
                        ActiveScanRegistry(
                            DefaultDiagnosticsTimelineSource(
                                profileCatalog = stores,
                                scanRecordStore = stores,
                                artifactReadStore = stores,
                                bypassUsageHistoryStore = stores,
                                mapper = DiagnosticsBoundaryMapper(json),
                                scope = backgroundScope,
                                json = json,
                            ),
                        ),
                    json = json,
                    homeRunLease = DiagnosticsHomeRunLease(),
                )

            val admitted = service.admitAutomaticProbe()

            assertNull(admitted)
        }

    @Test
    fun `automatic admission skips an undecodable automatic-probe profile`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            stores.upsertProfile(
                com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity(
                    id = "automatic-probing",
                    name = "Automatic probing",
                    source = "test",
                    version = 1,
                    requestJson = """{"profileId":"automatic-probing"}""",
                    updatedAt = 1L,
                ),
            )
            val service = scanAdmissionService(stores, activeScanRegistry(stores, backgroundScope, json), json)

            assertNull(service.admitAutomaticProbe())
        }

    @Test
    fun `manual admission rejects hidden automatic probe explicitly`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            stores.seedDefaultProfile(json)
            val registry = activeScanRegistry(stores, backgroundScope, json)
            val service = scanAdmissionService(stores, registry, json)

            registry.registerBridge(
                bridge = FakeNetworkDiagnosticsBridge(json),
                sessionId = "hidden-probe",
                registerActiveBridge = false,
            )

            val admission = service.admitManualStart()

            assertTrue(admission is ManualStartAdmission.HiddenAutomaticProbeConflict)
        }

    @Test
    fun `manual admission rejects visible scan as already active`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val registry = activeScanRegistry(stores, backgroundScope, json)
            val service = scanAdmissionService(stores, registry, json)
            registry.registerBridge(
                FakeNetworkDiagnosticsBridge(json),
                sessionId = "visible-scan",
                registerActiveBridge = true,
            )

            registry.updateProgress(
                "visible-scan",
                ScanProgress(
                    sessionId = "visible-scan",
                    phase = "running",
                    completedSteps = 0,
                    totalSteps = 1,
                    message = "running",
                ),
            )

            try {
                service.admitManualStart()
                fail("Expected manual admission to be rejected")
            } catch (error: DiagnosticsScanStartRejectedException) {
                assertEquals(DiagnosticsScanStartRejectionReason.ScanAlreadyActive, error.reason)
            }
        }

    @Test
    fun `manual admission rejects an undecodable profile request as unreadable`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            stores.upsertProfile(
                com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity(
                    id = "legacy",
                    name = "Legacy",
                    source = "bundled",
                    version = 1,
                    requestJson = """{"profileId":"legacy"}""",
                    updatedAt = 1L,
                ),
            )
            val service = scanAdmissionService(stores, activeScanRegistry(stores, backgroundScope, json), json)

            try {
                service.admitManualStart(selectedProfileId = "legacy")
                fail("Expected manual admission to be rejected")
            } catch (error: DiagnosticsScanStartRejectedException) {
                assertEquals(DiagnosticsScanStartRejectionReason.ProfileUnreadable, error.reason)
            }
        }

    @Test
    fun `legal safety policy blocks unsafe region matched profiles`() {
        val decision =
            ProfileSpecWire(
                profileId = "ru-sensitive",
                displayName = "RU sensitive",
                intentBucket = DiagnosticsProfileIntentBucket.MANUAL_SENSITIVE,
                legalSafety = DiagnosticsLegalSafety.UNSAFE,
                regionTag = "ru",
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        manualOnly = true,
                        allowBackground = false,
                        requiresRawPath = false,
                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                    ),
            ).resolveLegalSafetyPolicy(countryCode = "ru")

        assertEquals(DiagnosticsJurisdictionProfileAccess.BLOCKED, decision.access)
        assertFalse(decision.requiresExplicitConsent)
    }

    @Test
    fun `legal safety policy leaves region scoped profiles allowed outside jurisdiction`() {
        val decision =
            ProfileSpecWire(
                profileId = "ru-sensitive",
                displayName = "RU sensitive",
                intentBucket = DiagnosticsProfileIntentBucket.MANUAL_SENSITIVE,
                legalSafety = DiagnosticsLegalSafety.SENSITIVE,
                regionTag = "ru",
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        manualOnly = true,
                        allowBackground = false,
                        requiresRawPath = false,
                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                    ),
            ).resolveLegalSafetyPolicy(countryCode = "ge")

        assertEquals(DiagnosticsJurisdictionProfileAccess.ALLOWED, decision.access)
        assertFalse(decision.requiresExplicitConsent)
    }
}

private fun activeScanRegistry(
    stores: FakeDiagnosticsHistoryStores,
    scope: kotlinx.coroutines.CoroutineScope,
    json: kotlinx.serialization.json.Json,
): ActiveScanRegistry =
    ActiveScanRegistry(
        DefaultDiagnosticsTimelineSource(
            profileCatalog = stores,
            scanRecordStore = stores,
            artifactReadStore = stores,
            bypassUsageHistoryStore = stores,
            mapper = DiagnosticsBoundaryMapper(json),
            scope = scope,
            json = json,
        ),
    )

private fun scanAdmissionService(
    stores: FakeDiagnosticsHistoryStores,
    registry: ActiveScanRegistry,
    json: kotlinx.serialization.json.Json,
): ScanAdmissionService =
    ScanAdmissionService(
        appSettingsRepository = FakeAppSettingsRepository(),
        profileCatalog = stores,
        activeScanRegistry = registry,
        json = json,
        homeRunLease = DiagnosticsHomeRunLease(),
    )
