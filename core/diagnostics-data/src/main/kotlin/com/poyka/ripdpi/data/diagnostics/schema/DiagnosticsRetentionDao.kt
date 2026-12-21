package com.poyka.ripdpi.data.diagnostics.schema

import androidx.room.Dao
import androidx.room.Query

@Suppress("TooManyFunctions")
@Dao
interface DiagnosticsRetentionDao {
    @Query("SELECT EXISTS(SELECT 1 FROM diagnostics_durable_state WHERE substr(`key`, 1, length(:prefix)) = :prefix)")
    suspend fun hasRetentionMarker(prefix: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM scan_sessions WHERE status = 'running')")
    suspend fun hasRunningScan(): Boolean

    @Query(
        """
        SELECT
            (SELECT IFNULL(SUM(length(CAST(IFNULL(reportJson, summary) AS BLOB))), 0) FROM scan_sessions) +
            (SELECT IFNULL(SUM(length(CAST(detailJson AS BLOB))), 0) FROM probe_results) +
            (SELECT IFNULL(SUM(length(CAST(payloadJson AS BLOB))), 0) FROM home_diagnostics_runs) +
            (SELECT IFNULL(SUM(length(CAST(payloadJson AS BLOB))), 0) FROM network_snapshots) +
            (SELECT IFNULL(SUM(length(CAST(payloadJson AS BLOB))), 0) FROM diagnostic_context_snapshots) +
            (SELECT IFNULL(SUM(length(CAST(strategyJson AS BLOB))), 0) FROM bypass_usage_sessions) +
            (SELECT IFNULL(SUM(length(CAST(message AS BLOB))), 0) FROM native_session_events) +
            (SELECT IFNULL(SUM(length(CAST(connectionState AS BLOB))), 0) FROM telemetry_samples)
        """,
    )
    suspend fun historyPayloadBytes(): Long

    @Query(
        """
        SELECT
            (SELECT IFNULL(SUM(length(CAST(proxyConfigJson AS BLOB))), 0) FROM remembered_network_policies) +
            (SELECT IFNULL(SUM(length(CAST(pathJson AS BLOB))), 0) FROM network_dns_path_preferences) +
            (SELECT IFNULL(SUM(length(CAST(pathKey AS BLOB))), 0) FROM network_dns_blocked_paths) +
            (SELECT IFNULL(SUM(length(CAST(edgesJson AS BLOB))), 0) FROM network_edge_preferences)
        """,
    )
    suspend fun networkPayloadBytes(): Long

    @Query("DELETE FROM network_snapshots WHERE capturedAt < :threshold")
    suspend fun deleteSnapshotsOlderThan(threshold: Long)

    @Query("DELETE FROM diagnostic_context_snapshots WHERE capturedAt < :threshold")
    suspend fun deleteContextOlderThan(threshold: Long)

    @Query(
        """
        DELETE FROM telemetry_samples
        WHERE createdAt < :threshold
            AND NOT EXISTS (
                SELECT 1 FROM diagnostics_durable_state AS outbox
                WHERE outbox.`key` = 'runtime_terminal_outbox:' || telemetry_samples.connectionSessionId
            )
        """,
    )
    suspend fun deleteTelemetryOlderThan(threshold: Long)

    @Query(
        """
        DELETE FROM native_session_events
        WHERE createdAt < :threshold
            AND NOT EXISTS (
                SELECT 1 FROM diagnostics_durable_state AS outbox
                WHERE outbox.`key` = 'runtime_terminal_outbox:' || native_session_events.connectionSessionId
            )
        """,
    )
    suspend fun deleteNativeEventsOlderThan(threshold: Long)

    @Query("DELETE FROM export_records WHERE createdAt < :threshold")
    suspend fun deleteExportRecordsOlderThan(threshold: Long)

    @Query(
        """
        DELETE FROM bypass_usage_sessions
        WHERE finishedAt IS NOT NULL
            AND finishedAt < :threshold
            AND NOT EXISTS (
                SELECT 1 FROM diagnostics_durable_state AS outbox
                WHERE outbox.`key` = 'runtime_terminal_outbox:' || bypass_usage_sessions.id
            )
        """,
    )
    suspend fun deleteBypassUsageSessionsOlderThan(threshold: Long)

    @Query(
        """
        DELETE FROM remembered_network_policies
        WHERE updatedAt < :threshold
            AND NOT EXISTS (
                SELECT 1 FROM diagnostics_durable_state AS dependency
                WHERE substr(dependency.`key`, 1, length('runtime_terminal_policy:')) =
                        'runtime_terminal_policy:'
                    AND dependency.value = CAST(remembered_network_policies.id AS TEXT)
            )
        """,
    )
    suspend fun deleteRememberedNetworkPoliciesOlderThan(threshold: Long)

    @Query("DELETE FROM network_dns_path_preferences WHERE updatedAt < :threshold")
    suspend fun deleteNetworkDnsPathPreferencesOlderThan(threshold: Long)

    @Query("DELETE FROM network_dns_blocked_paths WHERE updatedAt < :threshold")
    suspend fun deleteBlockedPathsOlderThan(threshold: Long)

    @Query("DELETE FROM network_edge_preferences WHERE updatedAt < :threshold")
    suspend fun deleteNetworkEdgePreferencesOlderThan(threshold: Long)

    @Query("DELETE FROM probe_results WHERE createdAt < :threshold")
    suspend fun deleteProbeResultsOlderThan(threshold: Long)

    @Query("DELETE FROM scan_sessions WHERE finishedAt IS NOT NULL AND finishedAt < :threshold")
    suspend fun deleteScanSessionsOlderThan(threshold: Long)
}
