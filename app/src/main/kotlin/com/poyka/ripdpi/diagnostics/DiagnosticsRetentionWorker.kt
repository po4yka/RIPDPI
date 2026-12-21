package com.poyka.ripdpi.diagnostics

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsHistoryRetentionStore
import com.poyka.ripdpi.diagnostics.dpi.reach.purgeExpiredDiagnosticKeylogs
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import com.poyka.ripdpi.proto.AppSettings
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retry
import java.util.concurrent.TimeUnit

private const val MaxDeferredRetries = 3
private const val SettingsRetryDelayMillis = 1_000L

internal fun retentionChanges(settings: Flow<AppSettings>): Flow<Int> =
    settings
        .retry(MaxDeferredRetries.toLong()) { failure ->
            if (failure !is Exception || failure is kotlinx.coroutines.CancellationException) return@retry false
            delay(SettingsRetryDelayMillis)
            true
        }.map { it.diagnosticsHistoryRetentionDays }
        .distinctUntilChanged()
        .drop(1)
        .filter { it > 0 }

internal suspend fun trimDiagnosticsHistory(
    retentionDays: Int,
    retentionStore: DiagnosticsHistoryRetentionStore,
    archiveExporter: DiagnosticsArchiveExporter,
    runAttemptCount: Int,
): ListenableWorker.Result {
    val complete = retentionStore.trimOldData(retentionDays)
    archiveExporter.cleanupCache()
    return if (!complete && runAttemptCount < MaxDeferredRetries) {
        ListenableWorker.Result.retry()
    } else {
        ListenableWorker.Result.success()
    }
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
                    runAttemptCount,
                )
            }.getOrElse { failure ->
                if (failure is kotlinx.coroutines.CancellationException || failure !is Exception) throw failure
                Result.retry()
            }

        companion object {
            const val UniqueWorkName = "ripdpi.diagnostics.retention"

            fun enqueueForSettingsChange(context: Context) {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "$UniqueWorkName.changed",
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<DiagnosticsRetentionWorker>().build(),
                )
            }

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
