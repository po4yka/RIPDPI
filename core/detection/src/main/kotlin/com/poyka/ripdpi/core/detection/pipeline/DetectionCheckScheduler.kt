@file:Suppress("MagicNumber")

package com.poyka.ripdpi.core.detection.pipeline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.poyka.ripdpi.core.detection.DetectionCheckRunner
import com.poyka.ripdpi.core.detection.DetectionHistoryEntry
import com.poyka.ripdpi.core.detection.DetectionHistoryRepository
import com.poyka.ripdpi.core.detection.DetectionRunnerConfig
import com.poyka.ripdpi.core.detection.R
import com.poyka.ripdpi.core.detection.Verdict
import com.poyka.ripdpi.core.detection.hasIncompleteChecks
import com.poyka.ripdpi.core.detection.verdict.StealthScore
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.status.AppStatus
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

interface DetectionObservationStarter {
    fun startObserving(
        context: Context,
        scope: CoroutineScope,
    )
}

@Singleton
class DetectionCheckScheduler
    @Inject
    constructor(
        @param:ApplicationContext private val appContext: Context,
        private val serviceStateStore: ServiceStateStore,
        private val networkFingerprintProvider: NetworkFingerprintProvider,
        private val detectionCheckRunner: DetectionCheckRunner,
        private val detectionHistoryStore: DetectionHistoryRepository,
    ) : DetectionObservationStarter {
        private var observeJob: Job? = null
        private var handoverJob: Job? = null

        init {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val localized = ContextCompat.getContextForLanguage(appContext)
                val channel =
                    NotificationChannel(
                        CHANNEL_ID,
                        localized.getString(R.string.detection_alert_channel_name),
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = localized.getString(R.string.detection_alert_channel_description)
                    }
                nm.createNotificationChannel(channel)
            }
        }

        override fun startObserving(
            context: Context,
            scope: CoroutineScope,
        ) {
            if (observeJob != null) return
            observeJob =
                scope.launch {
                    serviceStateStore.status
                        .distinctUntilChangedBy { it.first }
                        .collectLatest { (status) ->
                            if (status == AppStatus.Running) runQuickCheck(context)
                        }
                }
        }

        fun observeNetworkChanges(
            context: Context,
            scope: CoroutineScope,
            handoverEvents: SharedFlow<*>,
        ) {
            if (handoverJob != null) return
            handoverJob =
                scope.launch {
                    serviceStateStore.status
                        .distinctUntilChangedBy { it.first }
                        .collectLatest { (status) ->
                            if (status == AppStatus.Running) handoverEvents.collectLatest { runQuickCheck(context) }
                        }
                }
        }

        fun stopObserving() {
            observeJob?.cancel()
            observeJob = null
            handoverJob?.cancel()
            handoverJob = null
        }

        private val quickCheckLock = Mutex()

        private suspend fun runQuickCheck(context: Context) = quickCheckLock.withLock { runQuickCheckLocked(context) }

        private suspend fun runQuickCheckLocked(context: Context) {
            try {
                val network = networkFingerprintProvider.capture()
                val networkKey = network?.scopeKey() ?: "unknown"
                val config =
                    DetectionRunnerConfig(
                        ownPackageName = context.packageName,
                        includeGeoIpCheck = false,
                        includeIpComparisonCheck = false,
                        includeIcmpSpoofingCheck = false,
                        includeRttTriangulationCheck = false,
                        includeCdnPullingCheck = false,
                        includeCallTransportCheck = false,
                        includeBypassCheck = false,
                        includeLocationCheck = false,
                        includeDnsLeakCheck = false,
                        includeWebRtcCheck = false,
                        includeTlsFingerprintCheck = false,
                        includeTimingAnalysis = false,
                    )
                val result = detectionCheckRunner.run(context = context, config = config)
                if (
                    networkFingerprintProvider.capture() != network ||
                    serviceStateStore.status.value.first != AppStatus.Running
                ) {
                    return
                }
                val score = StealthScore.compute(result)
                val previous = detectionHistoryStore.findByFingerprint(networkKey)
                if (isAlarming(result.verdict.name, score) &&
                    previous != null &&
                    !isAlarming(previous.verdict, previous.stealthScore)
                ) {
                    postNotification(context, score, result.verdict)
                }

                detectionHistoryStore.save(
                    DetectionHistoryEntry(
                        networkFingerprint = networkKey,
                        networkSummary =
                            network?.summary()?.let { "${it.transport}/${it.identityKind}" } ?: "Unknown network",
                        timestamp = System.currentTimeMillis(),
                        verdict = result.verdict.name,
                        stealthScore = score,
                        measurementsComplete = !result.hasIncompleteChecks(),
                        evidenceCount =
                            result.geoIp.evidence.size +
                                result.directSigns.evidence.size +
                                result.indirectSigns.evidence.size,
                    ),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                Log.w(LogTags.DIAGNOSTICS, "Background detection check failed")
            }
        }

        private fun isAlarming(
            verdict: String,
            score: Int,
        ) = verdict == Verdict.DETECTED.name || score < 50

        private fun postNotification(
            context: Context,
            score: Int,
            verdict: Verdict,
        ) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val localized = ContextCompat.getContextForLanguage(context)

            val title =
                when (verdict) {
                    Verdict.DETECTED -> localized.getString(R.string.detection_alert_title_detected, score)
                    Verdict.NEEDS_REVIEW -> localized.getString(R.string.detection_alert_title_needs_review, score)
                    Verdict.NOT_DETECTED -> return
                }
            val openDetectionCheck =
                context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse(DETECTION_CHECK_DEEP_LINK)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }

            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(localized.getString(R.string.detection_alert_body))
                    .setContentIntent(
                        openDetectionCheck?.let {
                            PendingIntent.getActivity(
                                context,
                                NOTIFICATION_ID,
                                it,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                            )
                        },
                    ).setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()

            nm.notify(NOTIFICATION_ID, notification)
        }

        companion object {
            private const val CHANNEL_ID = "detection_alerts"
            private const val NOTIFICATION_ID = 9001
            const val DETECTION_CHECK_DEEP_LINK = "ripdpi://detection-check"
        }
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class DetectionCheckSchedulerBindingsModule {
    @Binds
    @Singleton
    abstract fun bindDetectionObservationStarter(scheduler: DetectionCheckScheduler): DetectionObservationStarter
}
