package com.poyka.ripdpi.data.diagnostics.schema.scan

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DiagnosticsScanDao : DiagnosticsProbeResultDao {
    @Query(
        ScanSessionProjection + """
        WHERE (launchOrigin IS NULL OR launchOrigin != 'home_detection_local')
          AND (:beforeTime IS NULL OR startedAt < :beforeTime OR (startedAt = :beforeTime AND id < :beforeId))
        ORDER BY startedAt DESC, id DESC LIMIT :limit
        """,
    )
    fun observeRecentScanSessions(
        limit: Int = 50,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<ScanSessionEntity>>

    @Query(
        ScanSessionProjection + """
        WHERE id = (
            SELECT id FROM scan_sessions
            WHERE status = 'completed' AND finishedAt IS NOT NULL
              AND (launchOrigin IS NULL OR launchOrigin != 'home_detection_local')
            ORDER BY finishedAt DESC, startedAt DESC, id DESC LIMIT 1
        )
        """,
    )
    suspend fun getLatestCompletedScanSession(): ScanSessionEntity?

    @Query(
        ScanSessionProjection + """
        WHERE (launchOrigin IS NULL OR launchOrigin != 'home_detection_local')
          AND status = 'completed' AND finishedAt IS NOT NULL
          AND reportJson LIKE '%"strategyProbeReport"%'
          AND reportJson NOT LIKE '%"strategyProbeReport":null%'
          AND reportJson NOT LIKE '%"strategyProbeReport": null%'
          AND length(CAST(reportJson AS BLOB)) <= 1500000
        ORDER BY startedAt DESC LIMIT 1
        """,
    )
    fun observeLatestStrategyProbeSession(): Flow<ScanSessionEntity?>

    @Query("$ScanSessionProjection WHERE id = :sessionId LIMIT 1")
    suspend fun getScanSession(sessionId: String): ScanSessionEntity?

    @Query(
        "UPDATE scan_sessions SET status = 'failed', summary = :summary, finishedAt = COALESCE(finishedAt, :now) " +
            "WHERE status = 'running'",
    )
    suspend fun interruptRunningScans(
        summary: String,
        now: Long,
    )

    @Query(
        """
        UPDATE scan_sessions
        SET summary = :summary, status = CASE WHEN status = 'completed' THEN 'failed' ELSE status END
        WHERE id = :sessionId AND (
            status = 'running' OR (
                status = 'completed' AND reportCompletionKind = 'PARTIAL_RESULTS'
                AND reportTerminationReason = 'USER_CANCELLED'
            )
        )
        """,
    )
    suspend fun updateRunningSummary(
        sessionId: String,
        summary: String,
    )

    @Upsert
    suspend fun upsertScanSession(session: ScanSessionEntity)

    @Query("DELETE FROM scan_sessions")
    suspend fun deleteAllScanSessions()
}

interface DiagnosticsProbeResultDao {
    @Query("SELECT * FROM probe_results WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getProbeResults(sessionId: String): List<ProbeResultEntity>

    @Upsert
    suspend fun insertProbeResults(results: List<ProbeResultEntity>)

    @Query("DELETE FROM probe_results WHERE sessionId = :sessionId")
    suspend fun deleteProbeResultsForSession(sessionId: String)

    @Query("DELETE FROM probe_results")
    suspend fun deleteAllProbeResults()
}

private const val ScanSessionProjection = """
        SELECT id, profileId, approachProfileId, approachProfileName, strategyId, strategyLabel, strategyJson,
               pathMode, serviceMode, status, summary,
               CASE WHEN length(CAST(reportJson AS BLOB)) <= 1500000 THEN reportJson ELSE NULL END AS reportJson,
               reportCompletionKind, reportTerminationReason,
               startedAt, finishedAt, launchOrigin, triggerType, triggerClassification, triggerOccurredAt,
               triggerPreviousFingerprintHash, triggerCurrentFingerprintHash, networkScopeKey,
               networkTransport, matrixTargetSetRevision, matrixProbeRevision, matrixConfigRevision
        FROM scan_sessions
"""
