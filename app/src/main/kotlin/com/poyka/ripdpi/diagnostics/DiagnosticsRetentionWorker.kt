package com.poyka.ripdpi.diagnostics

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsHistoryRetentionStore
import com.poyka.ripdpi.diagnostics.dpi.reach.purgeExpiredDiagnosticKeylogs
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

internal suspend fun trimDiagnosticsHistory(
    retentionDays: Int,
    retentionStore: DiagnosticsHistoryRetentionStore,
    archiveExporter: DiagnosticsArchiveExporter,
) {
    retentionStore.trimOldData(retentionDays)
    archiveExporter.cleanupCache()
}

@HiltWorker
class DiagnosticsRetentionWorker
    @AssistedInject
    internal constructor(
        @Assisted appContext: Context,
        @Assisted workerParams: WorkerParameters,
        private val settingsRepository: AppSettingsRepository,
        private val retentionStore: DiagnosticsHistoryRetentionStore,
        private val archiveExporter: DiagnosticsArchiveExporter,
    ) : CoroutineWorker(appContext, workerParams) {
        override suspend fun doWork(): Result =
            runCatching {
                purgeExpiredDiagnosticKeylogs(applicationContext.filesDir)
                trimDiagnosticsHistory(
                    settingsRepository.snapshot().diagnosticsHistoryRetentionDays,
                    retentionStore,
                    archiveExporter,
                )
            }.fold(
                onSuccess = { Result.success() },
                onFailure = { failure ->
                    if (failure is kotlinx.coroutines.CancellationException || failure !is Exception) throw failure
                    Result.retry()
                },
            )

        companion object {
            const val UniqueWorkName = "ripdpi.diagnostics.retention"

            fun enqueuePeriodic(context: Context) {
                val request = PeriodicWorkRequestBuilder<DiagnosticsRetentionWorker>(1, TimeUnit.DAYS).build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UniqueWorkName,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            }
        }
    }
