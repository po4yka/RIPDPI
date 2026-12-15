package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsStorageRecords
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.diagnostics.application.home.DefaultDiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.dpi.reach.KeylogRetentionPolicy
import com.poyka.ripdpi.diagnostics.export.DefaultDiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveFormat
import java.util.concurrent.TimeUnit
import javax.inject.Inject

enum class DiagnosticsStorageGroup { History, Networks, Archives, Captures, Keylogs }

class DiagnosticsStorage
    @Inject
    internal constructor(
        private val records: DiagnosticsStorageRecords,
        private val archives: DefaultDiagnosticsArchiveExporter,
        private val scans: DiagnosticsScanController,
        private val service: ServiceStateStore,
        private val homeRuns: DefaultDiagnosticsHomeCompositeRunService,
        private val settings: AppSettingsRepository,
    ) {
        suspend fun payloadBytes(
            group: DiagnosticsStorageGroup,
            localBytes: () -> Long,
        ): Long =
            when (group) {
                DiagnosticsStorageGroup.History -> records.historyBytes()
                DiagnosticsStorageGroup.Networks -> records.networkBytes()
                DiagnosticsStorageGroup.Archives -> archives.cachedArchiveBytes()
                else -> localBytes()
            }

        fun retentionHours(
            group: DiagnosticsStorageGroup,
            historyDays: Int,
        ): Long =
            when (group) {
                DiagnosticsStorageGroup.History, DiagnosticsStorageGroup.Networks -> {
                    TimeUnit.DAYS
                        .toHours(historyDays.toLong())
                }

                DiagnosticsStorageGroup.Archives -> {
                    TimeUnit.MILLISECONDS
                        .toHours(DiagnosticsArchiveFormat.maxArchiveAgeMs)
                }

                DiagnosticsStorageGroup.Keylogs -> {
                    KeylogRetentionPolicy().hoursToKeep.toLong()
                }

                DiagnosticsStorageGroup.Captures -> {
                    TimeUnit.DAYS.toHours(1)
                }
            }

        suspend fun clear(
            group: DiagnosticsStorageGroup,
            deleteLocalFiles: () -> Unit,
        ) = archives.withIdleArchiveStore {
            val config = settings.snapshot()
            check(service.status.value.first == AppStatus.Halted)
            check(!scans.hasActiveScan() && !scans.hasActiveHomeRun() && !scans.hiddenAutomaticProbeActive.value)
            when (group) {
                DiagnosticsStorageGroup.History -> {
                    homeRuns.clearHistory { records.clear(networks = false) }
                }

                DiagnosticsStorageGroup.Networks -> {
                    records.clear(networks = true)
                }

                DiagnosticsStorageGroup.Archives -> {
                    archives.deleteCachedArchives()
                }

                DiagnosticsStorageGroup.Captures -> {
                    deleteLocalFiles()
                }

                DiagnosticsStorageGroup.Keylogs -> {
                    check(
                        !config.detectionCheckDebugModeEnabled || config.detectionCheckPrivacyModeEnabled ||
                            config.detectionDiagnosticTlsKeylogPath.isBlank(),
                    )
                    deleteLocalFiles()
                }
            }
        }
    }
