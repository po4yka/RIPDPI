package com.poyka.ripdpi.data.diagnostics

import androidx.room.Dao
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.poyka.ripdpi.data.diagnostics.schema.DiagnosticsDurableStateDao
import com.poyka.ripdpi.data.diagnostics.schema.DiagnosticsDurableStateEntity
import com.poyka.ripdpi.data.diagnostics.schema.DiagnosticsExportDao
import com.poyka.ripdpi.data.diagnostics.schema.DiagnosticsRetentionDao
import com.poyka.ripdpi.data.diagnostics.schema.ExportRecordEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.DiagnosticsBypassUsageDao
import com.poyka.ripdpi.data.diagnostics.schema.policy.DiagnosticsNetworkPreferenceDao
import com.poyka.ripdpi.data.diagnostics.schema.policy.DiagnosticsRememberedPolicyDao
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsBlockedPathEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsPathPreferenceEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkEdgePreferenceEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticsProfileDao
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticsScanDao
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticsSnapshotDao
import com.poyka.ripdpi.data.diagnostics.schema.scan.HomeDiagnosticsRunDao
import com.poyka.ripdpi.data.diagnostics.schema.scan.HomeDiagnosticsRunEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.TargetPackVersionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.DiagnosticsNativeEventDao
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.DiagnosticsTelemetryDao
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity

@Dao
interface DiagnosticsDao :
    DiagnosticsProfileDao,
    DiagnosticsScanDao,
    DiagnosticsSnapshotDao,
    DiagnosticsTelemetryDao,
    DiagnosticsNativeEventDao,
    DiagnosticsExportDao,
    DiagnosticsBypassUsageDao,
    DiagnosticsRememberedPolicyDao,
    DiagnosticsNetworkPreferenceDao,
    DiagnosticsDurableStateDao,
    HomeDiagnosticsRunDao,
    DiagnosticsRetentionDao {
    @Transaction
    suspend fun persistFailureArtifacts(
        usageSession: BypassUsageSessionEntity,
        snapshot: NetworkSnapshotEntity?,
        context: DiagnosticContextEntity?,
        telemetry: TelemetrySampleEntity,
        event: NativeSessionEventEntity,
    ) {
        upsertBypassUsageSession(usageSession)
        snapshot?.let { upsertNetworkSnapshot(it) }
        context?.let { upsertContextSnapshot(it) }
        insertTelemetrySample(telemetry)
        insertNativeSessionEvent(event)
    }
}

@Database(
    entities = [
        DiagnosticProfileEntity::class,
        TargetPackVersionEntity::class,
        ScanSessionEntity::class,
        ProbeResultEntity::class,
        NetworkSnapshotEntity::class,
        DiagnosticContextEntity::class,
        TelemetrySampleEntity::class,
        NativeSessionEventEntity::class,
        ExportRecordEntity::class,
        BypassUsageSessionEntity::class,
        RememberedNetworkPolicyEntity::class,
        NetworkDnsPathPreferenceEntity::class,
        NetworkDnsBlockedPathEntity::class,
        NetworkEdgePreferenceEntity::class,
        DiagnosticsDurableStateEntity::class,
        HomeDiagnosticsRunEntity::class,
    ],
    version = 16,
    exportSchema = true,
)
abstract class DiagnosticsDatabase : RoomDatabase() {
    abstract fun diagnosticsDao(): DiagnosticsDao
}
