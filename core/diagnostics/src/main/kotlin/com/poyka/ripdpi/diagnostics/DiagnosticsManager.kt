package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.data.TrimmableCache
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.application.DefaultDiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.application.DefaultDiagnosticsResolverActions
import com.poyka.ripdpi.diagnostics.application.DefaultDiagnosticsScanController
import com.poyka.ripdpi.diagnostics.application.execution.AutomaticProbeLauncher
import com.poyka.ripdpi.diagnostics.application.home.DefaultDiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.application.home.DefaultDiagnosticsHomeWorkflowService
import com.poyka.ripdpi.diagnostics.application.planning.ActiveProbeSafetyPolicy
import com.poyka.ripdpi.diagnostics.application.planning.CachedProbeOutcome
import com.poyka.ripdpi.diagnostics.application.planning.DefaultProbeResultCache
import com.poyka.ripdpi.diagnostics.application.planning.ProbeResultCache
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionDetail
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.AndroidProcessExitHistorySource
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.DefaultLastExitInspector
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.DefaultProcessExitRuntimeReconciler
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.LastExitInspector
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.ProcessExitHistorySource
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.ProcessExitRuntimeReconciler
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.DefaultMemoryProfilingRegistrar
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.DefaultNativeMemoryProbe
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.MemoryProfilingRegistrar
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.NativeMemoryProbe
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedTransferComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadInput
import com.poyka.ripdpi.diagnostics.export.DefaultDiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DefaultDiagnosticsShareService
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveClock
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveIdGenerator
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import com.poyka.ripdpi.diagnostics.model.CircumventionTarget
import com.poyka.ripdpi.diagnostics.model.DiagnosticsArchive
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.ServiceTarget
import com.poyka.ripdpi.diagnostics.model.ShareSummary
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeAuditOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStarted
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomePacketCaptureDisposition
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeVerificationOutcome
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsActiveConnectionPolicySource
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsHistorySource
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsRememberedPolicySource
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.serialization.RipDpiPrettyContractJson
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.OutputStream
import java.util.UUID
import javax.inject.Named
import javax.inject.Singleton

interface DiagnosticsBootstrapper {
    suspend fun initialize()
}

interface DiagnosticsTimelineSource {
    val activeScanProgress: StateFlow<ScanProgress?>
    val activeConnectionSession: StateFlow<DiagnosticConnectionSession?>
    val profiles: Flow<List<DiagnosticProfile>>
    val sessions: Flow<List<DiagnosticScanSession>>
    val approachStats: Flow<List<BypassApproachSummary>>
    val snapshots: Flow<List<DiagnosticNetworkSnapshot>>
    val contexts: Flow<List<DiagnosticContextSnapshot>>
    val telemetry: Flow<List<DiagnosticTelemetrySample>>
    val nativeEvents: Flow<List<DiagnosticEvent>>
    val liveSnapshots: Flow<List<DiagnosticNetworkSnapshot>>
    val liveContexts: Flow<List<DiagnosticContextSnapshot>>
    val liveTelemetry: Flow<List<DiagnosticTelemetrySample>>
    val liveNativeEvents: Flow<List<DiagnosticEvent>>
    val exports: Flow<List<DiagnosticExportRecord>>
}

interface DiagnosticsHistorySource {
    fun observeConnectionSessions(
        limit: Int = 120,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<DiagnosticConnectionSession>>

    fun observeDiagnosticsSessions(
        limit: Int = 120,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<DiagnosticScanSession>>

    fun observeLatestStrategyTest(): Flow<DiagnosticScanSession?>

    fun observeNativeEvents(
        limit: Int = 250,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<DiagnosticEvent>>

    suspend fun loadConnectionDetail(sessionId: String): DiagnosticConnectionDetail?
}

interface DiagnosticsRememberedPolicySource {
    fun observePolicies(limit: Int = 64): Flow<List<DiagnosticsRememberedPolicy>>

    suspend fun deletePolicy(policy: DiagnosticsRememberedPolicy)

    suspend fun clearAll()
}

interface DiagnosticsActiveConnectionPolicySource {
    val activePolicies: StateFlow<Map<Mode, DiagnosticActiveConnectionPolicy>>

    fun current(mode: Mode): DiagnosticActiveConnectionPolicy? = activePolicies.value[mode]
}

interface DiagnosticsScanController {
    val hiddenAutomaticProbeActive: StateFlow<Boolean>

    suspend fun startScan(
        pathMode: ScanPathMode,
        selectedProfileId: String? = null,
        skipActiveScanCheck: Boolean = false,
        allowSensitiveProfileStart: Boolean = false,
        scanDeadlineMs: Long? = null,
        maxCandidates: Int? = null,
        targetOverrides: DiagnosticsScanTargetOverrides? = null,
    ): DiagnosticsManualScanStartResult

    suspend fun startScanOwnedBy(
        ownerId: String,
        pathMode: ScanPathMode,
        selectedProfileId: String? = null,
        skipActiveScanCheck: Boolean = false,
        allowSensitiveProfileStart: Boolean = false,
        scanDeadlineMs: Long? = null,
        maxCandidates: Int? = null,
        targetOverrides: DiagnosticsScanTargetOverrides? = null,
        resumeRuntimeAfterRawPath: Boolean = false,
    ): DiagnosticsManualScanStartResult =
        startScan(
            pathMode = pathMode,
            selectedProfileId = selectedProfileId,
            skipActiveScanCheck = skipActiveScanCheck,
            allowSensitiveProfileStart = allowSensitiveProfileStart,
            scanDeadlineMs = scanDeadlineMs,
            maxCandidates = maxCandidates,
            targetOverrides = targetOverrides,
        )

    suspend fun resolveHiddenProbeConflict(
        requestId: String,
        action: HiddenProbeConflictAction,
    ): DiagnosticsManualScanResolution

    suspend fun cancelActiveScan()

    suspend fun cancelScan(sessionId: String) = cancelActiveScan()

    fun activeSessionIdsOwnedBy(ownerId: String): Set<String> = emptySet()

    suspend fun releaseSessionsOwnedBy(ownerId: String) = Unit

    fun hasActiveScan(): Boolean = false

    fun hasActiveHomeRun(): Boolean = false

    suspend fun setActiveProfile(profileId: String)
}

data class DiagnosticsScanTargetOverrides(
    val domainTargets: List<DomainTarget>? = null,
    val serviceTargets: List<ServiceTarget>? = null,
    val circumventionTargets: List<CircumventionTarget>? = null,
    val selectiveMatrixHosts: List<String> = emptyList(),
    val tlsHopComparison: TlsHopComparisonConfig? = null,
    val quicVersionMatrix: QuicVersionMatrixConfig? = null,
    val verifiedDownload: VerifiedDownloadInput? = null,
    val verifiedUpload: VerifiedUploadInput? = null,
    val echComparison: VerifiedTransferComparisonInput? = null,
    val http3Comparison: VerifiedTransferComparisonInput? = null,
    val volumeComparison: TransferVolumeComparisonInput? = null,
    val blockcheckVerification: BlockcheckVerification? = null,
)

interface DiagnosticsDetailLoader {
    suspend fun loadSessionDetail(sessionId: String): DiagnosticSessionDetail

    suspend fun loadApproachDetail(
        kind: BypassApproachKind,
        id: String,
    ): BypassApproachDetail
}

interface DiagnosticsShareService {
    suspend fun buildShareSummary(sessionId: String?): ShareSummary

    suspend fun createArchive(request: DiagnosticsArchiveRequest): DiagnosticsArchive

    suspend fun writeArchive(
        request: DiagnosticsArchiveRequest,
        destination: OutputStream,
    ): Unit = error("Direct archive export is unavailable")
}

interface DiagnosticsResolverActions {
    suspend fun keepResolverRecommendationForSession(sessionId: String): Boolean

    suspend fun saveResolverRecommendation(sessionId: String): Boolean
}

interface DiagnosticsHomeWorkflowService {
    suspend fun currentFingerprintHash(): String?

    suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome

    suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome
}

interface DiagnosticsHomeCompositeRunService {
    suspend fun startHomeAnalysis(
        options: DiagnosticsHomeRunOptions = DiagnosticsHomeRunOptions(),
    ): DiagnosticsHomeCompositeRunStarted

    suspend fun startQuickAnalysis(
        options: DiagnosticsHomeRunOptions = DiagnosticsHomeRunOptions(),
    ): DiagnosticsHomeCompositeRunStarted

    fun observeHomeRun(runId: String): Flow<DiagnosticsHomeCompositeProgress>

    suspend fun cancelHomeRun(runId: String)

    suspend fun finalizeHomeRun(runId: String): DiagnosticsHomeCompositeOutcome

    suspend fun getCompletedRun(runId: String): DiagnosticsHomeCompositeOutcome?

    suspend fun lookupCachedOutcome(fingerprintHash: String): CachedProbeOutcome?

    suspend fun evictCachedOutcome(fingerprintHash: String)
}

data class DiagnosticsHomeRunOptions(
    val packetCaptureRequested: Boolean = false,
    val admitPacketCapture: suspend (String) -> DiagnosticsHomePacketCaptureDisposition = {
        DiagnosticsHomePacketCaptureDisposition.notRequested()
    },
    val settlePacketCapture: suspend (String) -> DiagnosticsHomePacketCaptureDisposition? = { null },
)

@Module
@InstallIn(SingletonComponent::class)
abstract class DiagnosticsStorageModule {
    @Binds
    @Singleton
    abstract fun bindProbeResultCache(cache: DefaultProbeResultCache): ProbeResultCache

    @Binds
    @IntoSet
    abstract fun bindProbeResultCacheTrimmable(cache: DefaultProbeResultCache): TrimmableCache

    @Binds
    @Singleton
    internal abstract fun bindDiagnosticsArchiveExporter(
        exporter: DefaultDiagnosticsArchiveExporter,
    ): DiagnosticsArchiveExporter

    companion object {
        @Provides
        @Singleton
        fun provideDiagnosticsArchiveIdGenerator(): DiagnosticsArchiveIdGenerator =
            DiagnosticsArchiveIdGenerator { UUID.randomUUID().toString() }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DiagnosticsManagerModule {
    @Binds
    @Singleton
    abstract fun bindDiagnosticsBootstrapper(bootstrapper: DefaultDiagnosticsBootstrapper): DiagnosticsBootstrapper

    @Binds
    @Singleton
    abstract fun bindDiagnosticsTimelineSource(source: DefaultDiagnosticsTimelineSource): DiagnosticsTimelineSource

    @Binds
    @Singleton
    internal abstract fun bindDiagnosticsScanController(
        controller: DefaultDiagnosticsScanController,
    ): DiagnosticsScanController

    @Binds
    @Singleton
    abstract fun bindDiagnosticsHistorySource(source: DefaultDiagnosticsHistorySource): DiagnosticsHistorySource

    @Binds
    @Singleton
    abstract fun bindDiagnosticsRememberedPolicySource(
        source: DefaultDiagnosticsRememberedPolicySource,
    ): DiagnosticsRememberedPolicySource

    @Binds
    @Singleton
    abstract fun bindDiagnosticsActiveConnectionPolicySource(
        source: DefaultDiagnosticsActiveConnectionPolicySource,
    ): DiagnosticsActiveConnectionPolicySource

    @Binds
    @Singleton
    internal abstract fun bindAutomaticProbeLauncher(
        controller: DefaultDiagnosticsScanController,
    ): AutomaticProbeLauncher

    @Binds
    @Singleton
    abstract fun bindDiagnosticsDetailLoader(loader: DefaultDiagnosticsDetailLoader): DiagnosticsDetailLoader

    @Binds
    @Singleton
    abstract fun bindDiagnosticsShareService(service: DefaultDiagnosticsShareService): DiagnosticsShareService

    @Binds
    @Singleton
    abstract fun bindDiagnosticsResolverActions(actions: DefaultDiagnosticsResolverActions): DiagnosticsResolverActions

    @Binds
    @Singleton
    internal abstract fun bindDiagnosticsHomeWorkflowService(
        service: DefaultDiagnosticsHomeWorkflowService,
    ): DiagnosticsHomeWorkflowService

    @Binds
    @Singleton
    internal abstract fun bindDiagnosticsHomeCompositeRunService(
        service: DefaultDiagnosticsHomeCompositeRunService,
    ): DiagnosticsHomeCompositeRunService

    @Binds
    @Singleton
    abstract fun bindLastExitInspector(inspector: DefaultLastExitInspector): LastExitInspector

    @Binds
    @Singleton
    internal abstract fun bindPreparedDiagnosticsExportService(
        exporter: DefaultDiagnosticsArchiveExporter,
    ): com.poyka.ripdpi.diagnostics.export.prepared.PreparedDiagnosticsExportService

    companion object {
        private const val AutomaticHandoverProbeDelaySeconds = 15L
        private const val AutomaticHandoverProbeCooldownHours = 24L
        private const val AutomaticStrategyFailureProbeCooldownHours = 4L
        private const val ImportBundledProfilesOnInitialize = true
        private const val MillisPerSecond = 1_000L
        private const val MinutesPerHour = 60L
        private const val SecondsPerMinute = 60L

        @Provides
        @Singleton
        @Named("diagnosticsJson")
        fun provideDiagnosticsJson(): Json = RipDpiPrettyContractJson

        @Provides
        @Singleton
        fun provideDiagnosticsArchiveClock(): DiagnosticsArchiveClock =
            DiagnosticsArchiveClock { System.currentTimeMillis() }

        @Provides
        @Singleton
        internal fun provideActiveProbeSafetyPolicy(): ActiveProbeSafetyPolicy =
            ActiveProbeSafetyPolicy(
                automaticHandoverProbeDelayMs = secondsToMillis(AutomaticHandoverProbeDelaySeconds),
                automaticHandoverProbeCooldownMs = hoursToMillis(AutomaticHandoverProbeCooldownHours),
                automaticStrategyFailureProbeCooldownMs = hoursToMillis(AutomaticStrategyFailureProbeCooldownHours),
            )

        @Provides
        @Named("importBundledProfilesOnInitialize")
        fun provideImportBundledProfilesOnInitialize(): Boolean = ImportBundledProfilesOnInitialize

        private fun secondsToMillis(seconds: Long): Long = seconds * MillisPerSecond

        private fun hoursToMillis(hours: Long): Long = secondsToMillis(hours * MinutesPerHour * SecondsPerMinute)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DiagnosticsRuntimeEvidenceModule {
    @Binds
    @Singleton
    abstract fun bindProcessExitRuntimeReconciler(
        reconciler: DefaultProcessExitRuntimeReconciler,
    ): ProcessExitRuntimeReconciler

    @Binds
    @Singleton
    internal abstract fun bindProcessExitHistorySource(
        source: AndroidProcessExitHistorySource,
    ): ProcessExitHistorySource

    @Binds
    @Singleton
    abstract fun bindMemoryProfilingRegistrar(registrar: DefaultMemoryProfilingRegistrar): MemoryProfilingRegistrar

    @Binds
    @Singleton
    abstract fun bindNativeMemoryProbe(probe: DefaultNativeMemoryProbe): NativeMemoryProbe
}
