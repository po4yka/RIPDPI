package com.poyka.ripdpi.startup

import android.app.Application
import androidx.work.Configuration
import com.poyka.ripdpi.backup.ResetEventRecorder
import com.poyka.ripdpi.core.detection.pipeline.DetectionObservationStarter
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsPathPreferenceEntity
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionSnapshot
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionStore
import com.poyka.ripdpi.data.runtime.BootSessionPointer
import com.poyka.ripdpi.data.runtime.BootSessionStateStore
import com.poyka.ripdpi.data.runtime.evidence.CdnEchPersistedCache
import com.poyka.ripdpi.data.runtime.evidence.PersistedEchEntry
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.store.backup.BackupRestoreUseCase
import com.poyka.ripdpi.data.subscription.delivery.BootstrapConsumer
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.LastExitInspector
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.MemoryProfilingRegistrar
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.platform.launcher.AppShortcutsPublisher
import com.poyka.ripdpi.platform.launcher.SelectorShortcutCapability
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.proxyimport.FakeProxyGroupRepository
import com.poyka.ripdpi.service.catalog.CdnEchSeedFromCache
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceStartupReconciler
import com.poyka.ripdpi.service.dns.DnsPathPreferenceInvalidator
import com.poyka.ripdpi.service.lifecycle.boot.BootSessionRecorder
import com.poyka.ripdpi.service.platform.io.OwnedTlsClientFactory
import com.poyka.ripdpi.service.platform.io.OwnedTlsFingerprintSelection
import com.poyka.ripdpi.service.routing.attribution.FlowAppAttributionStore
import com.poyka.ripdpi.service.routing.attribution.FlowAttribution
import com.poyka.ripdpi.service.telemetry.fieldreport.FieldReportLedger
import com.poyka.ripdpi.service.telemetry.fieldreport.FieldReportNetwork
import com.poyka.ripdpi.service.telemetry.fieldreport.FieldReportNetworkContext
import com.poyka.ripdpi.services.fieldreport.FieldReportConsentFollower
import com.poyka.ripdpi.strategy.StrategyPackService
import com.poyka.ripdpi.subscription.PendingBootstrapProvisioner
import com.poyka.ripdpi.subscription.SubscriptionAutoUpdateScheduler
import com.poyka.ripdpi.testsupport.FakeServiceStateStore
import com.poyka.ripdpi.testsupport.NoOpProfileMutationCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.inject.Provider

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = StartupTestApplication::class)
class AppStartupInitializerTest {
    private lateinit var application: Application

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
    }

    @Test
    fun `startup report marks all subsystems succeeded when initialization succeeds`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Succeeded, report.compatibilityReset.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.strategyPackInitialization.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.diagnosticsBootstrap.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.dnsPathInvalidatorRegistration.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.sharedPriorsWorkerEnqueue.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.cdnEchSeed.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.cdnEchWorkerEnqueue.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.subscriptionWorkerEnqueue.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.bootSessionRecorderRegistration.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.presetApply.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.pendingBootstrapProvision.status)
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertEquals(
                "App startup report: profile_mutation_recovery=succeeded, reset_event_consume=succeeded, " +
                    "compatibility_reset=succeeded, " +
                    "strategy_pack_initialization=succeeded, diagnostics_bootstrap=succeeded, " +
                    "dns_path_invalidator_registration=succeeded, " +
                    "shared_priors_refresh_worker_enqueue=succeeded, " +
                    "cdn_ech_seed_from_cache=succeeded, cdn_ech_refresh_worker_enqueue=succeeded, " +
                    "subscription_auto_update_worker_enqueue=succeeded, " +
                    "field_report_consent_follower=succeeded, " +
                    "boot_session_recorder_registration=succeeded, " +
                    "preset_apply=succeeded, " +
                    "pending_bootstrap_provision=succeeded",
                report.toLogMessage(),
            )
        }

    @Test
    fun `initialize returns while recovery is suspended and gates downstream startup`() =
        runTest {
            val recoveryStarted = CompletableDeferred<Unit>()
            val releaseRecovery = CompletableDeferred<Unit>()
            val profileMutations =
                object : ProfileMutationCoordinator by NoOpProfileMutationCoordinator {
                    override suspend fun recover() {
                        recoveryStarted.complete(Unit)
                        releaseRecovery.await()
                    }
                }
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    startupOverrides = StartupTestOverrides(profileMutations = profileMutations),
                    scope = backgroundScope,
                )

            initializer.initialize()
            runCurrent()
            recoveryStarted.await()

            assertEquals(AppStartupReadinessState.Pending, initializer.readiness.value)
            assertEquals(0, compatibilityResetter.calls)
            assertEquals(0, strategyPackService.initializeCalls)
            assertEquals(0, diagnosticsBootstrapper.calls)

            releaseRecovery.complete(Unit)
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `recovery failure keeps startup gated and skips downstream subsystems`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    startupOverrides =
                        StartupTestOverrides(
                            profileMutations =
                                object : ProfileMutationCoordinator by NoOpProfileMutationCoordinator {
                                    override suspend fun recover() = error("synthetic recovery failure")
                                },
                        ),
                    scope = backgroundScope,
                )

            initializer.initialize()
            runCurrent()
            initializer.readiness.first { it == AppStartupReadinessState.Failed }
            runCurrent()

            assertEquals(0, compatibilityResetter.calls)
            assertEquals(0, strategyPackService.initializeCalls)
            assertEquals(0, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `failed recovery can be retried once without parallel startup work`() =
        runTest {
            var recoveryAttempts = 0
            val releaseRetry = CompletableDeferred<Unit>()
            val retryStarted = CompletableDeferred<Unit>()
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val profileMutations =
                object : ProfileMutationCoordinator by NoOpProfileMutationCoordinator {
                    override suspend fun recover() {
                        recoveryAttempts += 1
                        if (recoveryAttempts == 1) error("first recovery failed")
                        retryStarted.complete(Unit)
                        releaseRetry.await()
                    }
                }
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    startupOverrides = StartupTestOverrides(profileMutations = profileMutations),
                    scope = backgroundScope,
                )

            initializer.initialize()
            initializer.readiness.first { it == AppStartupReadinessState.Failed }

            initializer.retryRecovery()
            initializer.retryRecovery()
            retryStarted.await()

            assertEquals(AppStartupReadinessState.Pending, initializer.readiness.value)
            assertEquals(2, recoveryAttempts)
            assertEquals(0, compatibilityResetter.calls)

            releaseRetry.complete(Unit)
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(1, compatibilityResetter.calls)
            initializer.retryRecovery()
            runCurrent()
            assertEquals(2, recoveryAttempts)
        }

    @Test
    fun `compatibility reset failure does not prevent strategy pack or diagnostics startup`() =
        runTest {
            val compatibilityResetter =
                RecordingAppCompatibilityResetter(
                    failure = IllegalStateException("compat-boom"),
                )
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Failed, report.compatibilityReset.status)
            assertEquals("compat-boom", report.compatibilityReset.errorMessage)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.strategyPackInitialization.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.diagnosticsBootstrap.status)
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertTrue(report.toLogMessage().contains("compatibility_reset=failed(error=compat-boom)"))
        }

    @Test
    fun `strategy pack initialization failure does not prevent diagnostics startup`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService =
                RecordingStrategyPackService(
                    initializeFailure = IllegalStateException("strategy-boom"),
                )
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Succeeded, report.compatibilityReset.status)
            assertEquals(AppStartupSubsystemStatus.Failed, report.strategyPackInitialization.status)
            assertEquals("strategy-boom", report.strategyPackInitialization.errorMessage)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.diagnosticsBootstrap.status)
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `diagnostics bootstrap failure does not prevent earlier startup steps`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper =
                RecordingDiagnosticsBootstrapper(
                    failure = IllegalStateException("diagnostics-boom"),
                )
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Succeeded, report.compatibilityReset.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.strategyPackInitialization.status)
            assertEquals(AppStartupSubsystemStatus.Failed, report.diagnosticsBootstrap.status)
            assertEquals("diagnostics-boom", report.diagnosticsBootstrap.errorMessage)
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `public initialize still starts detection observation when a subsystem fails`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService =
                RecordingStrategyPackService(
                    initializeFailure = IllegalStateException("strategy-boom"),
                )
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val detectionObservationStarter = RecordingDetectionObservationStarter()
            val lastExitInspector = RecordingLastExitInspector()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    detectionObservationStarter = detectionObservationStarter,
                    lastExitInspector = lastExitInspector,
                    scope = backgroundScope,
                )

            initializer.initialize()
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertEquals(1, lastExitInspector.calls)
            assertEquals(1, detectionObservationStarter.startCalls)
            assertEquals(application, detectionObservationStarter.contexts.single())
        }

    @Test
    fun `ready observer cannot race diagnostics bootstrap ahead of exit reconciliation`() =
        runTest {
            val reconciliationStarted = CompletableDeferred<Unit>()
            val releaseReconciliation = CompletableDeferred<Unit>()
            val startupOrder = mutableListOf<String>()
            val diagnosticsBootstrapper =
                RecordingDiagnosticsBootstrapper(
                    onInitialize = { startupOrder += "runtime_history_bootstrap" },
                )
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    lastExitInspector =
                        RecordingLastExitInspector(
                            onRecord = { startupOrder += "process_exit_reconciliation" },
                            started = reconciliationStarted,
                            release = releaseReconciliation,
                        ),
                    scope = backgroundScope,
                )
            backgroundScope.launch {
                initializer.readiness.first { it == AppStartupReadinessState.Ready }
                startupOrder += "ready_observed"
                diagnosticsBootstrapper.initialize()
            }

            initializer.initialize()
            reconciliationStarted.await()
            runCurrent()

            assertEquals(AppStartupReadinessState.Pending, initializer.readiness.value)
            assertEquals(listOf("process_exit_reconciliation"), startupOrder)
            assertEquals(0, diagnosticsBootstrapper.calls)

            releaseReconciliation.complete(Unit)
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(
                listOf(
                    "process_exit_reconciliation",
                    "runtime_history_bootstrap",
                    "ready_observed",
                    "runtime_history_bootstrap",
                ),
                startupOrder,
            )
            assertEquals(2, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `public initialize reconciles pending remote acceptance evidence`() =
        runTest {
            val callOrder = mutableListOf<String>()
            val reconciler = RecordingRemoteDeviceAcceptanceStartupReconciler { callOrder += "reconcile" }
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter { callOrder += "compatibility" },
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    remoteDeviceAcceptanceStartupReconciler = reconciler,
                    scope = backgroundScope,
                )

            initializer.initialize()
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(1, reconciler.calls)
            assertEquals(listOf("compatibility", "reconcile"), callOrder.take(2))
        }

    @Test
    fun `startup reconciliation completes before Ready can start a new acceptance run`() =
        runTest {
            val reconciliationStarted = CompletableDeferred<Unit>()
            val releaseReconciliation = CompletableDeferred<Unit>()
            val reconciler =
                RecordingRemoteDeviceAcceptanceStartupReconciler(
                    started = reconciliationStarted,
                    release = releaseReconciliation,
                )
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    remoteDeviceAcceptanceStartupReconciler = reconciler,
                    scope = backgroundScope,
                )
            var newRunStarted = false
            backgroundScope.launch {
                initializer.readiness.first { it == AppStartupReadinessState.Ready }
                newRunStarted = true
            }

            initializer.initialize()
            runCurrent()
            reconciliationStarted.await()

            assertEquals(AppStartupReadinessState.Pending, initializer.readiness.value)
            assertFalse(newRunStarted)
            assertFalse(reconciler.completed)

            releaseReconciliation.complete(Unit)
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertTrue(reconciler.completed)
            assertTrue(newRunStarted)
        }

    @Test
    fun `process exit scan failure does not stop later startup probes`() =
        runTest {
            val lastExitInspector =
                RecordingLastExitInspector(
                    failure = IllegalStateException("exit-scan-boom"),
                )
            val detectionObservationStarter = RecordingDetectionObservationStarter()
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    detectionObservationStarter = detectionObservationStarter,
                    lastExitInspector = lastExitInspector,
                    scope = backgroundScope,
                )

            initializer.initialize()
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(1, lastExitInspector.calls)
            assertEquals(1, detectionObservationStarter.startCalls)
        }

    @Test
    fun `process exit scan cancellation fails startup instead of leaving it pending`() =
        runTest {
            var inspectionCalls = 0
            val inspectionStarted = CompletableDeferred<Unit>()
            val lastExitInspector =
                object : LastExitInspector {
                    override suspend fun recordRecentProcessExits() {
                        inspectionCalls += 1
                        if (inspectionCalls == 1) {
                            inspectionStarted.complete(Unit)
                            throw CancellationException("secret-process-exit-canary")
                        }
                    }
                }
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val detectionObservationStarter = RecordingDetectionObservationStarter()
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    detectionObservationStarter = detectionObservationStarter,
                    lastExitInspector = lastExitInspector,
                    scope = backgroundScope,
                )

            initializer.initialize()
            inspectionStarted.await()
            runCurrent()

            assertEquals(AppStartupReadinessState.Failed, initializer.readiness.value)
            assertEquals(1, inspectionCalls)
            assertEquals(0, diagnosticsBootstrapper.calls)
            assertEquals(0, detectionObservationStarter.startCalls)

            initializer.retryRecovery()
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(2, inspectionCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertEquals(1, detectionObservationStarter.startCalls)
        }

    @Test
    fun `unexpected recovery exception fails startup and remains retryable`() =
        runTest {
            var reconciliationCalls = 0
            val reconciliationStarted = CompletableDeferred<Unit>()
            val reconciler =
                object : RemoteDeviceAcceptanceStartupReconciler {
                    override suspend fun reconcilePendingRun() {
                        reconciliationCalls += 1
                        if (reconciliationCalls == 1) {
                            reconciliationStarted.complete(Unit)
                            throw UnsupportedOperationException("synthetic unexpected recovery failure")
                        }
                    }
                }
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    remoteDeviceAcceptanceStartupReconciler = reconciler,
                    scope = backgroundScope,
                )

            initializer.initialize()
            reconciliationStarted.await()
            runCurrent()

            assertEquals(AppStartupReadinessState.Failed, initializer.readiness.value)

            initializer.retryRecovery()
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(2, reconciliationCalls)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = StartupTestApplication::class)
class AppStartupInitializerFailureTest {
    private lateinit var application: Application

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
    }

    @Test
    fun `startup recovery warnings never include throwable details`() {
        val canary = "secret-recovery-canary"

        StartupRecoveryWarning.entries.forEach { warning ->
            val message = startupRecoveryWarning(warning)
            assertFalse(message.contains(canary))
            assertFalse(message.contains("Throwable"))
            assertFalse(message.contains("Exception"))
        }
    }

    @Test
    fun `rejected preset is reported as failed and does not gate startup`() =
        runTest {
            fun initializer() =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    startupOverrides = StartupTestOverrides(presetAsset = "not a backup document"),
                    scope = backgroundScope,
                )

            val report = initializer().initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Failed, report.presetApply.status)
            val message = report.presetApply.errorMessage.orEmpty()
            assertTrue(message.startsWith("Packaged preset rejected: "))
            assertFalse(message.contains("not a backup document"))

            val gated = initializer()
            gated.initialize()
            assertEquals(
                AppStartupReadinessState.Ready,
                gated.readiness.first { it != AppStartupReadinessState.Pending },
            )
        }

    @Test
    fun `detection observation failure is swallowed after successful subsystem initialization`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val detectionObservationStarter =
                RecordingDetectionObservationStarter(
                    failure = IllegalStateException("detect-boom"),
                )
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    detectionObservationStarter = detectionObservationStarter,
                    scope = backgroundScope,
                )

            initializer.initialize()
            initializer.readiness.first { it == AppStartupReadinessState.Ready }
            runCurrent()

            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertEquals(1, detectionObservationStarter.startCalls)
        }

    @Test
    fun `startup provisions a pending bootstrap token without gating readiness`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(MockResponse.Builder().body("trojan://fixture-secret@relay.example:443#relay").build())
                server.start()
                val repository = FakeProxyGroupRepository()
                repository.add(
                    ProxyGroup(
                        "slot",
                        "Preset relay",
                        ProxyGroupType.SUBSCRIPTION,
                        0,
                        false,
                        subscription =
                            Subscription(
                                link = server.url("/bootstrap/fixture").toString(),
                                kind = SubscriptionKind.BOOTSTRAP,
                            ),
                    ),
                )
                val initializer =
                    createInitializer(
                        compatibilityResetter = RecordingAppCompatibilityResetter(),
                        strategyPackService = RecordingStrategyPackService(),
                        diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                        proxyGroupRepository = repository,
                        scope = backgroundScope,
                    )

                initializer.initialize()
                initializer.readiness.first { it == AppStartupReadinessState.Ready }
                val provisioned = repository.groups().first { groups -> groups.single().members.isNotEmpty() }

                assertEquals("fixture-secret", (provisioned.single().members.single() as ProxyProfile.Trojan).password)
                assertTrue(provisioned.single().subscription?.consumedAt != null)
                assertEquals(1, server.requestCount)
            }
        }

    @Test
    fun `initializeSubsystems preserves subsystem ordering`() =
        runTest {
            val callOrder = mutableListOf<String>()
            val initializer =
                createInitializer(
                    compatibilityResetter =
                        RecordingAppCompatibilityResetter(onReset = { callOrder += "compatibility" }),
                    strategyPackService =
                        RecordingStrategyPackService(onInitialize = { callOrder += "strategy" }),
                    diagnosticsBootstrapper =
                        RecordingDiagnosticsBootstrapper(onInitialize = { callOrder += "diagnostics" }),
                    dnsPathPreferenceInvalidator =
                        RecordingDnsPathPreferenceInvalidator(
                            application = application,
                            onRegister = { callOrder += "dns_path_invalidator" },
                        ),
                    scope = backgroundScope,
                )

            initializer.initializeSubsystems()

            assertEquals(listOf("compatibility", "strategy", "diagnostics", "dns_path_invalidator"), callOrder)
        }

    @Test
    fun `initializeSubsystems registers DNS path invalidator`() =
        runTest {
            val invalidator = RecordingDnsPathPreferenceInvalidator(application = application)
            val initializer =
                createInitializer(
                    compatibilityResetter = RecordingAppCompatibilityResetter(),
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper(),
                    dnsPathPreferenceInvalidator = invalidator,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(1, invalidator.registerCalls)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.dnsPathInvalidatorRegistration.status)
        }

    @Test
    fun `dns path invalidator failure does not prevent earlier startup steps`() =
        runTest {
            val invalidator =
                RecordingDnsPathPreferenceInvalidator(
                    application = application,
                    failure = IllegalStateException("dns-invalidator-boom"),
                )
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    dnsPathPreferenceInvalidator = invalidator,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Succeeded, report.compatibilityReset.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.strategyPackInitialization.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.diagnosticsBootstrap.status)
            assertEquals(AppStartupSubsystemStatus.Failed, report.dnsPathInvalidatorRegistration.status)
            assertEquals("dns-invalidator-boom", report.dnsPathInvalidatorRegistration.errorMessage)
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, strategyPackService.initializeCalls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertEquals(1, invalidator.registerCalls)
        }

    @Test
    fun `startup cancellation propagates and stops remaining subsystems`() =
        runTest {
            val compatibilityResetter =
                RecordingAppCompatibilityResetter(
                    failure = CancellationException("startup-cancelled"),
                )
            val strategyPackService = RecordingStrategyPackService()
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    scope = backgroundScope,
                )

            val thrown =
                try {
                    initializer.initializeSubsystems()
                    null
                } catch (error: CancellationException) {
                    error
                }

            assertEquals("startup-cancelled", thrown?.message)
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(0, strategyPackService.initializeCalls)
            assertEquals(0, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `unreadable reserves gate startup before recovery and retry after storage becomes readable`() =
        com.poyka.ripdpi.data.testing
            .RoomProfileFixture(
                application,
                com.poyka.ripdpi.testsupport
                    .testPauseAuthority(),
            ).use { storage ->
                runTest {
                    storage.initialize()
                    storage.groupCatalog.replace(emptyList())
                    var readable = false
                    storage.beforeOpen = { namespace, _ ->
                        if (namespace == "proxy_groups") check(readable) { "Saved catalogue is unreadable" }
                    }
                    val repository = storage.groups
                    assertTrue(runCatching { repository.groups().first() }.isFailure)
                    var recoveryCalls = 0
                    val profileMutations =
                        object : ProfileMutationCoordinator by NoOpProfileMutationCoordinator {
                            override suspend fun recover() {
                                recoveryCalls += 1
                            }
                        }
                    val compatibilityResetter = RecordingAppCompatibilityResetter()
                    val strategyPackService = RecordingStrategyPackService()
                    val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
                    val initializer =
                        createInitializer(
                            compatibilityResetter = compatibilityResetter,
                            strategyPackService = strategyPackService,
                            diagnosticsBootstrapper = diagnosticsBootstrapper,
                            proxyGroupRepository = repository,
                            startupOverrides = StartupTestOverrides(profileMutations = profileMutations),
                            scope = backgroundScope,
                        )
                    initializer.initialize()
                    initializer.readiness.first { it == AppStartupReadinessState.Failed }
                    assertEquals(0, recoveryCalls)
                    assertEquals(0, compatibilityResetter.calls)
                    assertEquals(0, strategyPackService.initializeCalls)
                    assertEquals(0, diagnosticsBootstrapper.calls)
                    readable = true
                    initializer.retryRecovery()
                    initializer.readiness.first { it == AppStartupReadinessState.Ready }
                    assertEquals(emptyList<ProxyGroup>(), repository.groups().first())
                    assertEquals(1, recoveryCalls)
                    assertEquals(1, compatibilityResetter.calls)
                    assertEquals(1, strategyPackService.initializeCalls)
                    assertEquals(1, diagnosticsBootstrapper.calls)
                }
            }

    @Test
    fun `non-exception error from a subsystem is recorded failed and does not abort remaining subsystems`() =
        runTest {
            val compatibilityResetter = RecordingAppCompatibilityResetter()
            // An Error (not an Exception) must still be demoted to Failed, not propagated -- the
            // isolation boundary catches Throwable, not just Exception. CancellationException is the
            // sole Throwable that is intentionally rethrown, so this must NOT be one.
            val strategyPackService =
                RecordingStrategyPackService(
                    initializeFailure = AssertionError("strategy-error"),
                )
            val diagnosticsBootstrapper = RecordingDiagnosticsBootstrapper()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = strategyPackService,
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    scope = backgroundScope,
                )

            // Returns normally: if the catch were narrowed to Exception, the Error would propagate
            // out of initializeSubsystems() here and fail the test.
            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Succeeded, report.compatibilityReset.status)
            assertEquals(AppStartupSubsystemStatus.Failed, report.strategyPackInitialization.status)
            assertEquals("strategy-error", report.strategyPackInitialization.errorMessage)
            // The next subsystem still ran -- the Error did not abort the loop.
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.diagnosticsBootstrap.status)
            assertEquals(1, diagnosticsBootstrapper.calls)
        }

    @Test
    fun `two optional subsystem failures are each recorded after catalogue validation`() =
        runTest {
            val compatibilityResetter =
                RecordingAppCompatibilityResetter(failure = IllegalStateException("compat-boom"))
            val diagnosticsBootstrapper =
                RecordingDiagnosticsBootstrapper(failure = IllegalStateException("diagnostics-boom"))
            val proxyGroupRepository = RecordingProxyGroupRepository()
            val initializer =
                createInitializer(
                    compatibilityResetter = compatibilityResetter,
                    strategyPackService = RecordingStrategyPackService(),
                    diagnosticsBootstrapper = diagnosticsBootstrapper,
                    proxyGroupRepository = proxyGroupRepository,
                    scope = backgroundScope,
                )

            val report = initializer.initializeSubsystems()

            assertEquals(AppStartupSubsystemStatus.Failed, report.compatibilityReset.status)
            assertEquals("compat-boom", report.compatibilityReset.errorMessage)
            assertEquals(AppStartupSubsystemStatus.Failed, report.diagnosticsBootstrap.status)
            assertEquals("diagnostics-boom", report.diagnosticsBootstrap.errorMessage)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.strategyPackInitialization.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.dnsPathInvalidatorRegistration.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.sharedPriorsWorkerEnqueue.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.cdnEchSeed.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.cdnEchWorkerEnqueue.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.subscriptionWorkerEnqueue.status)
            assertEquals(AppStartupSubsystemStatus.Succeeded, report.bootSessionRecorderRegistration.status)

            val log = report.toLogMessage()
            assertTrue(log.contains("compatibility_reset=failed(error=compat-boom)"))
            assertTrue(log.contains("diagnostics_bootstrap=failed(error=diagnostics-boom)"))
            assertEquals(1, compatibilityResetter.calls)
            assertEquals(1, diagnosticsBootstrapper.calls)
            assertEquals(2, proxyGroupRepository.listCalls)
        }
}

private data class StartupTestOverrides(
    val profileMutations: ProfileMutationCoordinator = NoOpProfileMutationCoordinator,
    val presetAsset: String? = null,
)

private fun createInitializer(
    compatibilityResetter: AppCompatibilityResetter,
    strategyPackService: StrategyPackService,
    diagnosticsBootstrapper: DiagnosticsBootstrapper,
    detectionObservationStarter: RecordingDetectionObservationStarter = RecordingDetectionObservationStarter(),
    application: Application = RuntimeEnvironment.getApplication(),
    dnsPathPreferenceInvalidator: RecordingDnsPathPreferenceInvalidator =
        RecordingDnsPathPreferenceInvalidator(application),
    proxyGroupRepository: ProxyGroupRepository = EmptyProxyGroupRepository,
    bootSessionRecorder: RecordingBootSessionRecorder = RecordingBootSessionRecorder(),
    resetEventRecorder: ResetEventRecorder = NoOpResetEventRecorder,
    lastExitInspector: LastExitInspector = NoOpLastExitInspector,
    memoryProfilingRegistrar: MemoryProfilingRegistrar = NoOpMemoryProfilingRegistrar,
    remoteDeviceAcceptanceStartupReconciler: RemoteDeviceAcceptanceStartupReconciler =
        NoOpRemoteDeviceAcceptanceStartupReconciler,
    startupOverrides: StartupTestOverrides = StartupTestOverrides(),
    scope: CoroutineScope,
): AppStartupInitializer =
    AppStartupInitializer(
        context = application,
        startupDataRecovery =
            StartupDataRecovery(compatibilityResetter, startupOverrides.profileMutations, proxyGroupRepository),
        diagnosticsBootstrapperProvider = constantProvider(diagnosticsBootstrapper),
        strategyPackService = strategyPackService,
        dnsPathPreferenceInvalidator = dnsPathPreferenceInvalidator,
        cdnEchSeedFromCache = CdnEchSeedFromCache(EmptyCdnEchPersistedCache),
        subscriptionAutoUpdateScheduler =
            SubscriptionAutoUpdateScheduler(application, proxyGroupRepository, SystemAppClock),
        bootSessionRecorder = bootSessionRecorder,
        startupDiagnosticsProbes =
            StartupDiagnosticsProbes(
                settingsRepository = NoOpAppSettingsRepository,
                detectionObservationStarter = detectionObservationStarter,
                lastExitInspector = lastExitInspector,
                memoryProfilingRegistrar = memoryProfilingRegistrar,
                remoteDeviceAcceptanceStartupReconciler = remoteDeviceAcceptanceStartupReconciler,
                resetEventRecorder = resetEventRecorder,
            ),
        presetApplier =
            object : PresetApplier(
                application,
                NoOpAppSettingsRepository,
                BackupRestoreUseCase(startupOverrides.profileMutations),
            ) {
                override fun readPreset(): String? = startupOverrides.presetAsset
            },
        fieldReportConsentFollower =
            FieldReportConsentFollower(
                application,
                NoOpAppSettingsRepository,
                FieldReportLedger(
                    File(application.noBackupFilesDir, "field_report_pending.json"),
                    { false },
                    { 0L },
                    { FieldReportNetwork("none", "other") },
                    { null },
                ),
                FieldReportNetworkContext(application, NoOpAppSettingsRepository, UnusedTlsClientFactory),
            ),
        pendingBootstrapProvisioner =
            PendingBootstrapProvisioner(proxyGroupRepository, BootstrapConsumer()) { expected, _, prepare ->
                if (expected !in proxyGroupRepository.list()) {
                    false
                } else {
                    proxyGroupRepository.update(prepare(emptyList()))
                    true
                }
            },
        appShortcutsPublisher =
            AppShortcutsPublisher(
                context = application,
                proxyGroupRepository = proxyGroupRepository,
                selectorSelectionStore = NoOpSelectorSelectionStore,
                selectorShortcutCapability = SelectorShortcutCapability(application),
                applicationScope = scope,
            ),
        applicationScope = scope,
    )

private object NoOpLastExitInspector : LastExitInspector {
    override suspend fun recordRecentProcessExits() = Unit
}

private class RecordingLastExitInspector(
    private val failure: Throwable? = null,
    private val onRecord: (() -> Unit)? = null,
    private val started: CompletableDeferred<Unit>? = null,
    private val release: CompletableDeferred<Unit>? = null,
) : LastExitInspector {
    var calls: Int = 0
        private set

    override suspend fun recordRecentProcessExits() {
        calls += 1
        onRecord?.invoke()
        started?.complete(Unit)
        release?.await()
        failure?.let { throw it }
    }
}

private object NoOpMemoryProfilingRegistrar : MemoryProfilingRegistrar {
    override fun register() = Unit
}

private object NoOpRemoteDeviceAcceptanceStartupReconciler : RemoteDeviceAcceptanceStartupReconciler {
    override suspend fun reconcilePendingRun() = Unit
}

private class RecordingRemoteDeviceAcceptanceStartupReconciler(
    private val started: CompletableDeferred<Unit>? = null,
    private val release: CompletableDeferred<Unit>? = null,
    private val onReconcile: (() -> Unit)? = null,
) : RemoteDeviceAcceptanceStartupReconciler {
    var calls: Int = 0
        private set
    var completed: Boolean = false
        private set

    override suspend fun reconcilePendingRun() {
        calls += 1
        onReconcile?.invoke()
        started?.complete(Unit)
        release?.await()
        completed = true
    }
}

private object NoOpResetEventRecorder : ResetEventRecorder {
    override fun recordResetInitiated() = Unit

    override fun hasPendingResetEvent(): Boolean = false

    override fun consumeResetEvent(): Boolean = false
}

private object NoOpSelectorSelectionStore : SelectorSelectionStore {
    override fun manualReceipt(groupId: String): com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt? = null

    override suspend fun selectReserved(
        groupId: String,
        profileId: String,
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    ): Boolean = error("Reserved activation is outside this fixture's scenario")

    override fun invalidatePendingSelection(groupId: String) = Unit

    override suspend fun snapshot(groupId: String): SelectorSelectionSnapshot =
        SelectorSelectionSnapshot(null, false, 0L)

    override suspend fun selectAutomatically(
        groupId: String,
        expected: SelectorSelectionSnapshot,
        profileId: String,
        isCurrent: () -> Boolean,
    ): Boolean = false

    override fun selectedProfileId(groupId: String): StateFlow<String?> = MutableStateFlow(null)

    override suspend fun select(
        groupId: String,
        profileId: String,
    ) = Unit

    override suspend fun clearSelection(groupId: String) = Unit

    override fun selection(groupId: String) = kotlinx.coroutines.flow.flowOf(SelectorSelectionSnapshot(null, false, 0L))

    override suspend fun resumeAutomatic(groupId: String) = Unit
}

private object EmptyProxyGroupRepository : ProxyGroupRepository {
    override suspend fun add(group: ProxyGroup) = Unit

    override suspend fun update(group: ProxyGroup) = Unit

    override suspend fun replaceAll(
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
        groups: List<ProxyGroup>,
    ) {
        val preparation =
            com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.Compensation,
                receipt.authority,
            )
        list().forEach { delete(preparation, it.id) }
        groups.forEach { add(it) }
    }

    override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
        replaceAll(
            com.poyka.ripdpi.testsupport
                .testPauseAuthority()
                .reserveStop(),
            groups,
        )
    }

    override suspend fun delete(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        id: String,
    ) = Unit

    override suspend fun list(): List<ProxyGroup> = emptyList()

    override fun groups(): kotlinx.coroutines.flow.Flow<List<ProxyGroup>> = kotlinx.coroutines.flow.flowOf(emptyList())
}

private class RecordingProxyGroupRepository(
    private val listFailure: Throwable? = null,
) : ProxyGroupRepository {
    var listCalls: Int = 0
        private set

    override suspend fun add(group: ProxyGroup) = Unit

    override suspend fun update(group: ProxyGroup) = Unit

    override suspend fun replaceAll(
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
        groups: List<ProxyGroup>,
    ) {
        val preparation =
            com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.Compensation,
                receipt.authority,
            )
        list().forEach { delete(preparation, it.id) }
        groups.forEach { add(it) }
    }

    override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
        replaceAll(
            com.poyka.ripdpi.testsupport
                .testPauseAuthority()
                .reserveStop(),
            groups,
        )
    }

    override suspend fun delete(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        id: String,
    ) = Unit

    override suspend fun list(): List<ProxyGroup> {
        listCalls += 1
        listFailure?.let { throw it }
        return emptyList()
    }

    override fun groups(): kotlinx.coroutines.flow.Flow<List<ProxyGroup>> = kotlinx.coroutines.flow.flowOf(emptyList())
}

private object EmptyCdnEchPersistedCache : CdnEchPersistedCache {
    override suspend fun load(): PersistedEchEntry? = null

    override suspend fun save(entry: PersistedEchEntry) = Unit

    override suspend fun clear() = Unit
}

private class RecordingAppCompatibilityResetter(
    private val failure: Throwable? = null,
    private val onReset: (() -> Unit)? = null,
) : AppCompatibilityResetter {
    var calls: Int = 0
        private set

    override fun resetIfNeeded() {
        calls += 1
        onReset?.invoke()
        failure?.let { throw it }
    }
}

private class RecordingStrategyPackService(
    private val initializeFailure: Throwable? = null,
    private val onInitialize: (() -> Unit)? = null,
) : StrategyPackService {
    var initializeCalls: Int = 0
        private set

    override fun initialize() {
        initializeCalls += 1
        onInitialize?.invoke()
        initializeFailure?.let { throw it }
    }

    override suspend fun refreshNow() {
        error("unused")
    }
}

private class RecordingDiagnosticsBootstrapper(
    private val failure: Throwable? = null,
    private val onInitialize: (() -> Unit)? = null,
) : DiagnosticsBootstrapper {
    var calls: Int = 0
        private set

    override suspend fun initialize() {
        calls += 1
        onInitialize?.invoke()
        failure?.let { throw it }
    }
}

private class RecordingDetectionObservationStarter(
    private val failure: Throwable? = null,
) : DetectionObservationStarter {
    var startCalls: Int = 0
        private set
    val contexts = mutableListOf<Application>()

    override fun startObserving(
        context: android.content.Context,
        scope: CoroutineScope,
    ) {
        startCalls += 1
        contexts += context as Application
        failure?.let { throw it }
    }
}

private fun constantProvider(bootstrapper: DiagnosticsBootstrapper): Provider<DiagnosticsBootstrapper> =
    object : Provider<DiagnosticsBootstrapper> {
        override fun get(): DiagnosticsBootstrapper = bootstrapper
    }

private class RecordingDnsPathPreferenceInvalidator(
    application: Application,
    private val failure: Throwable? = null,
    private val onRegister: (() -> Unit)? = null,
) : DnsPathPreferenceInvalidator(
        context = application,
        networkDnsPathPreferenceStore = NoOpNetworkDnsPathPreferenceStore,
        flowAppAttributionStore = NoOpFlowAppAttributionStore,
        appScope = CoroutineScope(SupervisorJob()),
        trackedPackages = emptySet(),
    ) {
    var registerCalls: Int = 0
        private set

    override fun register() {
        registerCalls += 1
        onRegister?.invoke()
        failure?.let { throw it }
    }

    override fun unregister() {
        // No-op for tests; the real receiver was never registered.
    }
}

/** Startup never sends a request in these tests, so any client creation is a test failure. */
private object UnusedTlsClientFactory : OwnedTlsClientFactory {
    override fun currentProfile(): String = OwnedTlsFingerprintSelection().profileId

    override fun selectionForAuthority(authority: String?): OwnedTlsFingerprintSelection =
        OwnedTlsFingerprintSelection()

    override fun create(
        forcedTlsVersions: List<TlsVersion>?,
        configure: OkHttpClient.Builder.() -> Unit,
    ): OkHttpClient = error("startup must not open an HTTP client")

    override fun createForAuthority(
        authority: String?,
        forcedTlsVersions: List<TlsVersion>?,
        configure: OkHttpClient.Builder.() -> Unit,
    ): OkHttpClient = error("startup must not open an HTTP client")
}

private object NoOpAppSettingsRepository : AppSettingsRepository {
    override val settings: kotlinx.coroutines.flow.Flow<AppSettings> =
        kotlinx.coroutines.flow.flowOf(AppSettings.getDefaultInstance())

    override suspend fun snapshot(): AppSettings = AppSettings.getDefaultInstance()

    override suspend fun update(transform: AppSettings.Builder.() -> Unit) = Unit

    override suspend fun replace(settings: AppSettings) = Unit
}

private object NoOpBootSessionStateStore : BootSessionStateStore {
    override fun lastSession(): BootSessionPointer? = null

    override fun recordSession(
        profileId: String,
        mode: Mode,
    ) = Unit

    override fun clear() = Unit

    override fun wasRunningAtUpdate(): Boolean = false

    override fun setWasRunningAtUpdate(value: Boolean) = Unit
}

private class RecordingBootSessionRecorder(
    private val failure: Throwable? = null,
    private val onRegister: (() -> Unit)? = null,
) : BootSessionRecorder(
        serviceStateStore = FakeServiceStateStore(),
        appSettingsRepository = NoOpAppSettingsRepository,
        bootSessionStateStore = NoOpBootSessionStateStore,
        appScope = CoroutineScope(SupervisorJob()),
    ) {
    var registerCalls: Int = 0
        private set

    override fun register() {
        registerCalls += 1
        onRegister?.invoke()
        failure?.let { throw it }
    }
}

private object NoOpNetworkDnsPathPreferenceStore : NetworkDnsPathPreferenceStore {
    override suspend fun getPreferredPath(fingerprintHash: String): EncryptedDnsPathCandidate? = null

    override suspend fun clearAll() {
        // no-op
    }

    override suspend fun deleteForFingerprint(fingerprintHash: String) {
        // no-op
    }

    override suspend fun rememberPreferredPath(
        fingerprint: NetworkFingerprint,
        path: EncryptedDnsPathCandidate,
        recordedAt: Long?,
    ): NetworkDnsPathPreferenceEntity = error("not used in startup tests")
}

private object NoOpFlowAppAttributionStore : FlowAppAttributionStore {
    override fun noteFlow(
        protocol: Int,
        localIp: String,
        localPort: Int,
        remoteIp: String,
        remotePort: Int,
    ) = Unit

    override fun resolveFlowUidOnly(
        protocol: Int,
        localIp: String,
        localPort: Int,
        remoteIp: String,
        remotePort: Int,
    ): Int = -1

    override fun lookup(ipSetDigest: String): FlowAttribution.Attributed? = null

    override fun invalidateOnAppUpdate(
        packageName: String,
        newVersionCode: Long,
    ) = Unit

    override fun clear() = Unit
}

/** Keeps real work scheduling available without starting the production Hilt graph. */
class StartupTestApplication :
    Application(),
    Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
}
