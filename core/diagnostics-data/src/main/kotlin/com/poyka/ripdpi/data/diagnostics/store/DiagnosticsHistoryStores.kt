package com.poyka.ripdpi.data.diagnostics.store

import androidx.room.withTransaction
import com.poyka.ripdpi.data.diagnostics.DiagnosticsDao
import com.poyka.ripdpi.data.diagnostics.DiagnosticsDatabase
import com.poyka.ripdpi.data.diagnostics.schema.DiagnosticsDurableStateEntity
import com.poyka.ripdpi.data.diagnostics.schema.ExportRecordEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsBlockedPathEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsPathPreferenceEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkEdgePreferenceEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.HomeDiagnosticsRunEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.TargetPackVersionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.DiagnosticsNativeEventArchiveSource
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.dns.NetworkDnsBlockedPathRetentionLimit
import com.poyka.ripdpi.data.dns.NetworkDnsBlockedPathRetentionMaxAgeMs
import com.poyka.ripdpi.data.dns.NetworkDnsPathPreferenceRetentionLimit
import com.poyka.ripdpi.data.dns.NetworkDnsPathPreferenceRetentionMaxAgeMs
import com.poyka.ripdpi.data.network.NetworkEdgePreferenceRetentionLimit
import com.poyka.ripdpi.data.network.NetworkEdgePreferenceRetentionMaxAgeMs
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyRetentionLimit
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyStatusValidated
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

internal const val DiagnosticsHistoryDayMillis = 24L * 60L * 60L * 1000L

internal fun diagnosticsHistoryRetentionThreshold(
    now: Long,
    retentionDays: Int,
): Long = now - retentionDays.toLong() * DiagnosticsHistoryDayMillis

fun interface DiagnosticsHistoryClock {
    fun now(): Long
}

@Singleton
class SystemDiagnosticsHistoryClock
    @Inject
    constructor() : DiagnosticsHistoryClock {
        override fun now(): Long = System.currentTimeMillis()
    }

interface DiagnosticsProfileCatalog {
    fun observeProfiles(): Flow<List<DiagnosticProfileEntity>>

    suspend fun getProfile(id: String): DiagnosticProfileEntity?

    suspend fun getPackVersion(packId: String): TargetPackVersionEntity?

    suspend fun getPackVersions(): List<TargetPackVersionEntity>

    suspend fun getProfileVersions(): Map<String, Int>

    suspend fun upsertProfile(profile: DiagnosticProfileEntity)

    suspend fun upsertPackVersion(version: TargetPackVersionEntity)
}

interface DiagnosticsScanRecordStore {
    fun observeRecentScanSessions(
        limit: Int = 50,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<ScanSessionEntity>>

    fun observeLatestStrategyProbeSession(): Flow<ScanSessionEntity?>

    suspend fun getLatestCompletedScanSession(): ScanSessionEntity?

    suspend fun getScanSession(sessionId: String): ScanSessionEntity?

    suspend fun getProbeResults(sessionId: String): List<ProbeResultEntity>

    suspend fun interruptRunningScans(
        summary: String,
        now: Long,
    )

    suspend fun updateRunningSummary(
        sessionId: String,
        summary: String,
    )

    suspend fun upsertScanSession(session: ScanSessionEntity)

    suspend fun persistCompletedScan(
        session: ScanSessionEntity,
        results: List<ProbeResultEntity>,
    ) {
        replaceProbeResults(session.id, results)
        upsertScanSession(session)
    }

    suspend fun replaceProbeResults(
        sessionId: String,
        results: List<ProbeResultEntity>,
    )
}

interface HomeDiagnosticsRunStore {
    suspend fun getHomeRun(runId: String): HomeDiagnosticsRunEntity?

    suspend fun upsertHomeRun(run: HomeDiagnosticsRunEntity)

    suspend fun persistCompletedHomeRun(
        run: HomeDiagnosticsRunEntity,
        detectionSession: ScanSessionEntity?,
        detectionResults: List<ProbeResultEntity>,
    ) {
        check(detectionSession != null || detectionResults.isEmpty()) {
            "Local detection probe results require a detection scan session"
        }
        detectionSession?.let { session ->
            val scanStore =
                requireNotNull(this as? DiagnosticsScanRecordStore) {
                    "Home diagnostics run store must also persist local detection scan evidence"
                }
            scanStore.persistCompletedScan(session, detectionResults)
        }
        upsertHomeRun(run)
    }
}

interface DiagnosticsArtifactReadStore :
    DiagnosticsArtifactObservationStore,
    DiagnosticsNativeArtifactReadStore,
    DiagnosticsExportArtifactReadStore

interface DiagnosticsArtifactObservationStore {
    fun observeSnapshots(limit: Int = 100): Flow<List<NetworkSnapshotEntity>>

    fun observeConnectionSnapshots(
        connectionSessionId: String,
        limit: Int = 100,
    ): Flow<List<NetworkSnapshotEntity>>

    fun observeContexts(limit: Int = 100): Flow<List<DiagnosticContextEntity>>

    fun observeConnectionContexts(
        connectionSessionId: String,
        limit: Int = 100,
    ): Flow<List<DiagnosticContextEntity>>

    fun observeTelemetry(limit: Int = 200): Flow<List<TelemetrySampleEntity>>

    fun observeConnectionTelemetry(
        connectionSessionId: String,
        limit: Int = 200,
    ): Flow<List<TelemetrySampleEntity>>
}

interface DiagnosticsNativeArtifactReadStore {
    fun observeNativeEvents(
        limit: Int = 250,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<NativeSessionEventEntity>>

    fun observeWarningNativeEvents(limit: Int): Flow<List<NativeSessionEventEntity>>

    fun observeConnectionNativeEvents(
        connectionSessionId: String,
        limit: Int = 250,
    ): Flow<List<NativeSessionEventEntity>>

    fun observeConnectionRootCauseEvents(
        connectionSessionId: String,
        limit: Int = 250,
    ): Flow<List<NativeSessionEventEntity>>

    fun observeConnectionNetworkTransitionEvents(connectionSessionId: String): Flow<List<NativeSessionEventEntity>>

    suspend fun getNativeSessionEvent(eventId: String): NativeSessionEventEntity?
}

interface DiagnosticsExportArtifactReadStore {
    fun observeExportRecords(limit: Int = 50): Flow<List<ExportRecordEntity>>
}

interface DiagnosticsArtifactQueryStore {
    suspend fun getSnapshotsForSession(
        sessionId: String,
        limit: Int = 200,
    ): List<NetworkSnapshotEntity>

    suspend fun getContextsForSession(
        sessionId: String,
        limit: Int = 200,
    ): List<DiagnosticContextEntity>

    suspend fun getLatestTelemetrySampleForFingerprint(
        activeMode: String,
        fingerprintHash: String,
        createdAfter: Long,
    ): TelemetrySampleEntity?

    suspend fun getTelemetryForArchiveStage(
        sessionId: String,
        connectionSessionIds: List<String>,
        startedAt: Long,
        finishedAt: Long,
        limit: Int,
    ): List<TelemetrySampleEntity>

    suspend fun getNativeEventsForSession(
        sessionId: String,
        limit: Int = 500,
    ): List<NativeSessionEventEntity>

    suspend fun getWarningNativeEventsForSession(
        sessionId: String,
        limit: Int,
    ): List<NativeSessionEventEntity>

    suspend fun getRelayAttemptTraceEvents(
        connectionSessionId: String,
        runtimeId: String,
        attemptId: Long,
        limit: Int,
    ): List<NativeSessionEventEntity>

    suspend fun getNativeEventById(id: String): NativeSessionEventEntity?

    suspend fun getGlobalNativeEvents(limit: Int = 250): List<NativeSessionEventEntity>
}

interface DiagnosticsArchiveNativeEventQueryStore {
    suspend fun getNativeEventArchiveSourceForSession(
        sessionId: String,
        newestLimit: Int,
        criticalClassLimit: Int,
    ): DiagnosticsNativeEventArchiveSource

    suspend fun getGlobalNativeEventArchiveSource(
        newestLimit: Int,
        criticalClassLimit: Int,
    ): DiagnosticsNativeEventArchiveSource
}

interface DiagnosticsArtifactWriteStore {
    suspend fun upsertSnapshot(snapshot: NetworkSnapshotEntity)

    suspend fun upsertContextSnapshot(snapshot: DiagnosticContextEntity)

    suspend fun insertTelemetrySample(sample: TelemetrySampleEntity)

    suspend fun insertNativeSessionEvent(event: NativeSessionEventEntity)

    suspend fun insertNativeSessionEvents(events: List<NativeSessionEventEntity>)

    suspend fun insertExportRecord(record: ExportRecordEntity)
}

interface RawPathSettlementStore {
    suspend fun stageRawPathSettlement(marker: DiagnosticsDurableStateEntity): DiagnosticsDurableStateEntity

    suspend fun getPendingRawPathSettlements(limit: Int = 64): List<DiagnosticsDurableStateEntity>

    suspend fun commitRawPathSettlement(
        marker: DiagnosticsDurableStateEntity,
        context: DiagnosticContextEntity,
        terminalSession: ScanSessionEntity,
    ): Boolean

    suspend fun quarantineMalformedRawPathSettlement(
        marker: DiagnosticsDurableStateEntity,
        quarantineMarker: DiagnosticsDurableStateEntity,
        sessionId: String,
        terminalSummary: String,
        finishedAt: Long,
    ): Boolean
}

const val RawPathSettlementDurableStatePrefix = "raw_path_settlement:"
const val RawPathSettlementQuarantineStatePrefix = "raw_path_settlement_quarantine:"

interface DiagnosticsFailureArtifactWriteStore {
    suspend fun persistFailureArtifacts(
        usageSession: BypassUsageSessionEntity,
        snapshot: NetworkSnapshotEntity?,
        context: DiagnosticContextEntity?,
        telemetry: TelemetrySampleEntity,
        event: NativeSessionEventEntity,
    )
}

interface DiagnosticsDurableStateObservationStore {
    fun observeDurableStateByPrefix(keyPrefix: String): Flow<List<DiagnosticsDurableStateEntity>>
}

interface DiagnosticsDurableStateReadStore : DiagnosticsDurableStateObservationStore {
    suspend fun getDurableState(key: String): DiagnosticsDurableStateEntity?
}

interface DiagnosticsDurableStateWriteStore : DiagnosticsDurableStateReadStore {
    suspend fun upsertDurableState(state: DiagnosticsDurableStateEntity)

    suspend fun upsertBoundedDurableState(
        state: DiagnosticsDurableStateEntity,
        keyPrefix: String,
        minimumUpdatedAt: Long,
        retainCount: Int,
    )

    suspend fun clearDurableStateIfCurrent(
        key: String,
        expectedValue: String,
    ): Boolean

    suspend fun replaceDurableStateIfCurrent(
        state: DiagnosticsDurableStateEntity,
        expectedValue: String,
    ): Boolean

    suspend fun clearDurableStateAndDependencyIfCurrent(
        key: String,
        expectedValue: String,
        dependencyKey: String,
        expectedDependencyValue: String,
    ): Boolean =
        getDurableState(dependencyKey)?.value == expectedDependencyValue &&
            clearDurableStateIfCurrent(key, expectedValue) &&
            clearDurableStateIfCurrent(dependencyKey, expectedDependencyValue)

    suspend fun insertNativeSessionEventAndUpsertDurableState(
        event: NativeSessionEventEntity,
        state: DiagnosticsDurableStateEntity,
    )

    suspend fun insertNativeSessionEventAndUpsertDurableStateIfCurrent(
        event: NativeSessionEventEntity,
        state: DiagnosticsDurableStateEntity,
        expectedValue: String,
    ): Boolean

    suspend fun insertNativeSessionEventAndClearDurableState(
        event: NativeSessionEventEntity,
        key: String,
        expectedValue: String,
    )

    suspend fun insertNativeSessionEventAndClearDurableStateIfCurrent(
        event: NativeSessionEventEntity,
        key: String,
        expectedValue: String,
    ): Boolean

    suspend fun reconcileDurableStateWithTerminalEvent(
        key: String,
        expectedValue: String,
        replacementState: DiagnosticsDurableStateEntity,
        terminalEventId: String,
        missingTerminalEvent: NativeSessionEventEntity,
    )
}

interface DiagnosticsDurableStateStore : DiagnosticsDurableStateWriteStore

interface BypassUsageHistoryStore {
    fun observeBypassUsageSessions(
        limit: Int = 100,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<BypassUsageSessionEntity>>

    suspend fun getBypassUsageSession(sessionId: String): BypassUsageSessionEntity?

    suspend fun upsertBypassUsageSession(session: BypassUsageSessionEntity)
}

interface RememberedNetworkPolicyRecordStore {
    fun observeRememberedNetworkPolicies(limit: Int = 64): Flow<List<RememberedNetworkPolicyEntity>>

    suspend fun getRememberedNetworkPolicy(
        fingerprintHash: String,
        mode: String,
    ): RememberedNetworkPolicyEntity?

    suspend fun getRememberedNetworkPolicyById(id: Long): RememberedNetworkPolicyEntity?

    suspend fun findValidatedRememberedNetworkPolicy(
        fingerprintHash: String,
        mode: String,
    ): RememberedNetworkPolicyEntity?

    suspend fun upsertRememberedNetworkPolicy(policy: RememberedNetworkPolicyEntity): Long

    suspend fun clearRememberedNetworkPolicies()

    suspend fun deleteRememberedNetworkPolicy(id: Long)

    suspend fun countRememberedNetworkPoliciesForFingerprint(fingerprintHash: String): Int

    suspend fun pruneRememberedNetworkPolicies()
}

interface NetworkDnsPathPreferenceRecordStore {
    suspend fun getNetworkDnsPathPreference(fingerprintHash: String): NetworkDnsPathPreferenceEntity?

    suspend fun upsertNetworkDnsPathPreference(preference: NetworkDnsPathPreferenceEntity): Long

    suspend fun clearNetworkDnsPathPreferences()

    suspend fun deleteNetworkDnsPathPreferencesForFingerprint(fingerprintHash: String)

    suspend fun pruneNetworkDnsPathPreferences()
}

interface NetworkDnsBlockedPathStore {
    suspend fun getBlockedPathKeys(fingerprintHash: String): Set<String>

    suspend fun recordBlockedPath(
        fingerprintHash: String,
        pathKey: String,
        blockReason: String,
    )

    suspend fun clearAll()

    suspend fun clearForFingerprint(fingerprintHash: String)
}

interface NetworkEdgePreferenceRecordStore {
    suspend fun getNetworkEdgePreference(
        fingerprintHash: String,
        host: String,
        transportKind: String,
    ): NetworkEdgePreferenceEntity?

    suspend fun getNetworkEdgePreferencesForFingerprint(fingerprintHash: String): List<NetworkEdgePreferenceEntity>

    suspend fun upsertNetworkEdgePreference(preference: NetworkEdgePreferenceEntity): Long

    suspend fun clearNetworkEdgePreferences()

    suspend fun deleteNetworkEdgePreferencesForFingerprint(fingerprintHash: String)

    suspend fun pruneNetworkEdgePreferences()
}

interface DiagnosticsHistoryRetentionStore {
    suspend fun trimOldData(retentionDays: Int): Boolean
}

interface DiagnosticsHistoryResetStore {
    suspend fun clearRuntimeHistory()
}

@Singleton
class RoomDiagnosticsProfileCatalog
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
    ) : DiagnosticsProfileCatalog {
        override fun observeProfiles(): Flow<List<DiagnosticProfileEntity>> = dao.observeProfiles()

        override suspend fun getProfile(id: String): DiagnosticProfileEntity? = dao.getProfile(id)

        override suspend fun getPackVersion(packId: String): TargetPackVersionEntity? = dao.getPackVersion(packId)

        override suspend fun getPackVersions(): List<TargetPackVersionEntity> = dao.getPackVersions()

        override suspend fun getProfileVersions(): Map<String, Int> =
            dao.getProfileVersions().associate { it.id to it.version }

        override suspend fun upsertProfile(profile: DiagnosticProfileEntity) {
            dao.upsertProfile(profile)
        }

        override suspend fun upsertPackVersion(version: TargetPackVersionEntity) {
            dao.upsertPackVersion(version)
        }
    }

@Singleton
class RoomDiagnosticsScanRecordStore
    @Inject
    constructor(
        private val db: DiagnosticsDatabase,
        private val dao: DiagnosticsDao,
    ) : DiagnosticsScanRecordStore {
        override fun observeRecentScanSessions(
            limit: Int,
            beforeTime: Long?,
            beforeId: String?,
        ): Flow<List<ScanSessionEntity>> = dao.observeRecentScanSessions(limit, beforeTime, beforeId)

        override fun observeLatestStrategyProbeSession(): Flow<ScanSessionEntity?> =
            dao.observeLatestStrategyProbeSession()

        override suspend fun getLatestCompletedScanSession(): ScanSessionEntity? = dao.getLatestCompletedScanSession()

        override suspend fun getScanSession(sessionId: String): ScanSessionEntity? = dao.getScanSession(sessionId)

        override suspend fun getProbeResults(sessionId: String): List<ProbeResultEntity> =
            dao.getProbeResults(sessionId)

        override suspend fun interruptRunningScans(
            summary: String,
            now: Long,
        ) {
            dao.interruptRunningScans(summary, now)
        }

        override suspend fun updateRunningSummary(
            sessionId: String,
            summary: String,
        ) {
            dao.updateRunningSummary(sessionId, summary)
        }

        override suspend fun upsertScanSession(session: ScanSessionEntity) {
            dao.upsertScanSession(session)
        }

        override suspend fun persistCompletedScan(
            session: ScanSessionEntity,
            results: List<ProbeResultEntity>,
        ) {
            db.withTransaction {
                dao.upsertScanSession(session)
                dao.deleteProbeResultsForSession(session.id)
                if (results.isNotEmpty()) {
                    dao.insertProbeResults(results)
                }
            }
        }

        override suspend fun replaceProbeResults(
            sessionId: String,
            results: List<ProbeResultEntity>,
        ) {
            db.withTransaction {
                dao.deleteProbeResultsForSession(sessionId)
                if (results.isNotEmpty()) {
                    dao.insertProbeResults(results)
                }
            }
        }
    }

@Singleton
class RoomHomeDiagnosticsRunStore
    @Inject
    constructor(
        private val db: DiagnosticsDatabase,
        private val dao: DiagnosticsDao,
    ) : HomeDiagnosticsRunStore {
        override suspend fun getHomeRun(runId: String): HomeDiagnosticsRunEntity? = dao.getHomeDiagnosticsRun(runId)

        override suspend fun upsertHomeRun(run: HomeDiagnosticsRunEntity) {
            dao.upsertHomeDiagnosticsRun(run)
        }

        override suspend fun persistCompletedHomeRun(
            run: HomeDiagnosticsRunEntity,
            detectionSession: ScanSessionEntity?,
            detectionResults: List<ProbeResultEntity>,
        ) {
            check(detectionSession != null || detectionResults.isEmpty()) {
                "Local detection probe results require a detection scan session"
            }
            db.withTransaction {
                detectionSession?.let { session ->
                    dao.upsertScanSession(session)
                    dao.deleteProbeResultsForSession(session.id)
                    if (detectionResults.isNotEmpty()) {
                        dao.insertProbeResults(detectionResults)
                    }
                }
                dao.upsertHomeDiagnosticsRun(run)
            }
        }
    }

@Singleton
class RoomDiagnosticsFailureArtifactStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
    ) : DiagnosticsFailureArtifactWriteStore {
        override suspend fun persistFailureArtifacts(
            usageSession: BypassUsageSessionEntity,
            snapshot: NetworkSnapshotEntity?,
            context: DiagnosticContextEntity?,
            telemetry: TelemetrySampleEntity,
            event: NativeSessionEventEntity,
        ) {
            dao.persistFailureArtifacts(
                usageSession = usageSession,
                snapshot = snapshot,
                context = context,
                telemetry = telemetry,
                event = event,
            )
        }
    }

@Singleton
class RoomBypassUsageHistoryStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
    ) : BypassUsageHistoryStore {
        override fun observeBypassUsageSessions(
            limit: Int,
            beforeTime: Long?,
            beforeId: String?,
        ): Flow<List<BypassUsageSessionEntity>> = dao.observeBypassUsageSessions(limit, beforeTime, beforeId)

        override suspend fun getBypassUsageSession(sessionId: String): BypassUsageSessionEntity? =
            dao.getBypassUsageSession(sessionId)

        override suspend fun upsertBypassUsageSession(session: BypassUsageSessionEntity) {
            dao.upsertBypassUsageSession(session)
        }
    }

@Singleton
class RoomRememberedNetworkPolicyRecordStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val clock: DiagnosticsHistoryClock,
    ) : RememberedNetworkPolicyRecordStore {
        override fun observeRememberedNetworkPolicies(limit: Int): Flow<List<RememberedNetworkPolicyEntity>> =
            dao.observeRememberedNetworkPolicies(limit)

        override suspend fun getRememberedNetworkPolicy(
            fingerprintHash: String,
            mode: String,
        ): RememberedNetworkPolicyEntity? =
            dao.getRememberedNetworkPolicy(
                fingerprintHash = fingerprintHash,
                mode = mode,
            )

        override suspend fun getRememberedNetworkPolicyById(id: Long): RememberedNetworkPolicyEntity? =
            dao.getRememberedNetworkPolicyById(id)

        override suspend fun findValidatedRememberedNetworkPolicy(
            fingerprintHash: String,
            mode: String,
        ): RememberedNetworkPolicyEntity? =
            dao.findValidatedRememberedNetworkPolicy(
                fingerprintHash = fingerprintHash,
                mode = mode,
                validatedStatus = RememberedNetworkPolicyStatusValidated,
                sessionSource = RememberedNetworkPolicySource.MANUAL_SESSION.storageValue,
                now = clock.now(),
            )

        override suspend fun upsertRememberedNetworkPolicy(policy: RememberedNetworkPolicyEntity): Long =
            dao.upsertRememberedNetworkPolicy(policy)

        override suspend fun clearRememberedNetworkPolicies() {
            dao.clearRememberedNetworkPolicies()
        }

        override suspend fun deleteRememberedNetworkPolicy(id: Long) {
            dao.deleteRememberedNetworkPolicyById(id)
        }

        override suspend fun countRememberedNetworkPoliciesForFingerprint(fingerprintHash: String): Int =
            dao.countRememberedNetworkPoliciesForFingerprint(fingerprintHash)

        override suspend fun pruneRememberedNetworkPolicies() {
            dao.trimRememberedNetworkPoliciesToCount(RememberedNetworkPolicyRetentionLimit)
        }
    }

@Singleton
class RoomNetworkDnsPathPreferenceRecordStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val clock: DiagnosticsHistoryClock,
    ) : NetworkDnsPathPreferenceRecordStore {
        override suspend fun getNetworkDnsPathPreference(fingerprintHash: String): NetworkDnsPathPreferenceEntity? =
            dao.getNetworkDnsPathPreference(fingerprintHash)

        override suspend fun upsertNetworkDnsPathPreference(preference: NetworkDnsPathPreferenceEntity): Long =
            dao.upsertNetworkDnsPathPreference(preference)

        override suspend fun clearNetworkDnsPathPreferences() {
            dao.clearNetworkDnsPathPreferences()
        }

        override suspend fun deleteNetworkDnsPathPreferencesForFingerprint(fingerprintHash: String) {
            dao.deleteNetworkDnsPathPreferencesForFingerprint(fingerprintHash)
        }

        override suspend fun pruneNetworkDnsPathPreferences() {
            val staleThreshold = clock.now() - NetworkDnsPathPreferenceRetentionMaxAgeMs
            dao.deleteNetworkDnsPathPreferencesOlderThan(staleThreshold)
            dao.trimNetworkDnsPathPreferencesToCount(NetworkDnsPathPreferenceRetentionLimit)
        }
    }

private const val BlockedDnsPathTtlMs = 24L * 60L * 60L * 1_000L

@Singleton
class RoomNetworkDnsBlockedPathStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val clock: DiagnosticsHistoryClock,
    ) : NetworkDnsBlockedPathStore {
        override suspend fun getBlockedPathKeys(fingerprintHash: String): Set<String> =
            dao.getBlockedPathKeys(fingerprintHash, clock.now() - BlockedDnsPathTtlMs).toSet()

        override suspend fun recordBlockedPath(
            fingerprintHash: String,
            pathKey: String,
            blockReason: String,
        ) {
            dao.upsertBlockedPath(
                NetworkDnsBlockedPathEntity(
                    fingerprintHash = fingerprintHash,
                    pathKey = pathKey,
                    blockReason = blockReason,
                    updatedAt = clock.now(),
                ),
            )
            val staleThreshold = clock.now() - NetworkDnsBlockedPathRetentionMaxAgeMs
            dao.deleteBlockedPathsOlderThan(staleThreshold)
            dao.trimBlockedPathsToCount(NetworkDnsBlockedPathRetentionLimit)
        }

        override suspend fun clearAll() {
            dao.clearBlockedPaths()
        }

        override suspend fun clearForFingerprint(fingerprintHash: String) {
            dao.deleteBlockedPathsForFingerprint(fingerprintHash)
        }
    }

@Singleton
class RoomNetworkEdgePreferenceRecordStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val clock: DiagnosticsHistoryClock,
    ) : NetworkEdgePreferenceRecordStore {
        override suspend fun getNetworkEdgePreference(
            fingerprintHash: String,
            host: String,
            transportKind: String,
        ): NetworkEdgePreferenceEntity? =
            dao.getNetworkEdgePreference(
                fingerprintHash = fingerprintHash,
                host = host,
                transportKind = transportKind,
            )

        override suspend fun getNetworkEdgePreferencesForFingerprint(
            fingerprintHash: String,
        ): List<NetworkEdgePreferenceEntity> = dao.getNetworkEdgePreferencesForFingerprint(fingerprintHash)

        override suspend fun upsertNetworkEdgePreference(preference: NetworkEdgePreferenceEntity): Long =
            dao.upsertNetworkEdgePreference(preference)

        override suspend fun clearNetworkEdgePreferences() {
            dao.clearNetworkEdgePreferences()
        }

        override suspend fun deleteNetworkEdgePreferencesForFingerprint(fingerprintHash: String) {
            dao.deleteNetworkEdgePreferencesForFingerprint(fingerprintHash)
        }

        override suspend fun pruneNetworkEdgePreferences() {
            val staleThreshold = clock.now() - NetworkEdgePreferenceRetentionMaxAgeMs
            dao.deleteNetworkEdgePreferencesOlderThan(staleThreshold)
            dao.trimNetworkEdgePreferencesToCount(NetworkEdgePreferenceRetentionLimit)
        }
    }

@Singleton
class RoomDiagnosticsHistoryRetentionStore
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val clock: DiagnosticsHistoryClock,
    ) : DiagnosticsHistoryRetentionStore {
        override suspend fun trimOldData(retentionDays: Int): Boolean =
            when {
                retentionDays <= 0 -> true
                dao.countPendingTerminalOutboxes() > 0 -> false
                dao.hasRetentionMarker(RawPathSettlementDurableStatePrefix) -> false
                else -> trimBefore(diagnosticsHistoryRetentionThreshold(clock.now(), retentionDays))
            }

        private suspend fun trimBefore(threshold: Long): Boolean {
            val hasProtectedRows = dao.hasRetentionMarker(TerminalOutboxDurableStatePrefix)
            dao.deleteProbeResultsOlderThan(threshold)
            dao.deleteScanSessionsOlderThan(threshold)
            dao.deleteSnapshotsOlderThan(threshold)
            dao.deleteContextOlderThan(threshold)
            dao.deleteTelemetryOlderThan(threshold)
            dao.deleteNativeEventsOlderThan(threshold)
            dao.deleteExportRecordsOlderThan(threshold)
            dao.deleteBypassUsageSessionsOlderThan(threshold)
            rememberedNetworkPolicyWriteLock.withLock { dao.deleteRememberedNetworkPoliciesOlderThan(threshold) }
            dao.deleteNetworkDnsPathPreferencesOlderThan(threshold)
            dao.deleteBlockedPathsOlderThan(threshold)
            dao.deleteNetworkEdgePreferencesOlderThan(threshold)
            dao.deleteHomeDiagnosticsRunsOlderThan(threshold)
            return !hasProtectedRows
        }
    }

@Singleton
class RoomDiagnosticsHistoryResetStore
    @Inject
    constructor(
        private val db: DiagnosticsDatabase,
        private val dao: DiagnosticsDao,
    ) : DiagnosticsHistoryResetStore {
        override suspend fun clearRuntimeHistory() {
            rememberedNetworkPolicyWriteLock.withLock {
                db.withTransaction {
                    dao.deleteAllProbeResults()
                    dao.deleteAllScanSessions()
                    dao.deleteAllSnapshots()
                    dao.deleteAllContextSnapshots()
                    dao.deleteAllTelemetrySamples()
                    dao.deleteAllNativeEvents()
                    dao.deleteAllExportRecords()
                    dao.deleteAllBypassUsageSessions()
                    dao.clearRememberedNetworkPolicies()
                    dao.clearNetworkDnsPathPreferences()
                    dao.clearBlockedPaths()
                    dao.clearNetworkEdgePreferences()
                    dao.clearAllDiagnosticsDurableState()
                    dao.deleteAllHomeDiagnosticsRuns()
                }
            }
        }
    }
