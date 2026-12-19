package com.poyka.ripdpi.subscription

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.subscription.refresh.SubscriptionRefreshCoordinator
import com.poyka.ripdpi.subscription.refresh.SubscriptionRefreshRunResult
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import java.util.concurrent.TimeUnit

/** WorkManager's hard floor for a periodic refresh interval. */
const val WorkManagerMinIntervalMinutes: Long = 15L

/** Long-lived subscription groups eligible for an automatic refresh pass. */
private fun eligibleSubscriptions(
    groups: List<ProxyGroup>,
    nowMillis: Long,
): List<ProxyGroup> =
    groups.filter { group ->
        val subscription = group.subscription
        group.type == ProxyGroupType.SUBSCRIPTION &&
            subscription != null &&
            subscription.autoUpdate &&
            subscription.kind != SubscriptionKind.BOOTSTRAP &&
            subscription.lastRefreshFailure?.isTerminal != true &&
            subscription.tokenExpiresAtEpochMillis?.let { nowMillis >= it } != true
    }

fun subscriptionsDueForAutoUpdate(
    groups: List<ProxyGroup>,
    nowMillis: Long,
): List<ProxyGroup> =
    eligibleSubscriptions(groups, nowMillis).filter { group ->
        val subscription = checkNotNull(group.subscription)
        val last = subscription.lastRefreshAttemptAtEpochMillis.takeIf { it > 0L } ?: subscription.lastUpdated
        val interval = maxOf(subscription.autoUpdateDelay, WorkManagerMinIntervalMinutes)
        subscription.autoUpdateRetryPending || last <= 0L || nowMillis < last ||
            nowMillis - last >= TimeUnit.MINUTES.toMillis(interval)
    }

/** Shortest configured refresh delay, clamped to WorkManager's 15-minute floor. */
fun autoUpdateIntervalMinutes(
    groups: List<ProxyGroup>,
    nowMillis: Long,
): Long {
    val shortest =
        eligibleSubscriptions(groups, nowMillis)
            .mapNotNull { it.subscription?.autoUpdateDelay }
            .minOrNull()
            ?: WorkManagerMinIntervalMinutes
    return maxOf(shortest, WorkManagerMinIntervalMinutes)
}

/**
 * Calls [schedule] whenever the stored subscriptions change what the periodic work must be: whether any
 * subscription auto-updates, and at which interval. [initial] is what startup already scheduled. A
 * failed [schedule] call is logged, and the next change tries again.
 */
suspend fun followSubscriptionAutoUpdates(
    groups: Flow<List<ProxyGroup>>,
    initial: List<ProxyGroup>?,
    now: () -> Long,
    schedule: (List<ProxyGroup>) -> Unit,
) {
    fun key(current: List<ProxyGroup>): Pair<Boolean, Long> {
        val nowMillis = now()
        return eligibleSubscriptions(current, nowMillis).isEmpty() to
            autoUpdateIntervalMinutes(current, nowMillis)
    }
    var scheduledKey = initial?.let(::key)
    groups
        .catch { error -> autoUpdateLog.w { "stopped following subscriptions: ${error.javaClass.simpleName}" } }
        .collect { current ->
            val currentKey = key(current)
            if (currentKey != scheduledKey && trySchedule(schedule, current)) scheduledKey = currentKey
        }
}

private fun trySchedule(
    schedule: (List<ProxyGroup>) -> Unit,
    groups: List<ProxyGroup>,
): Boolean =
    try {
        schedule(groups)
        true
    } catch (ignored: Exception) {
        autoUpdateLog.w { "rescheduling auto-update failed: ${ignored.javaClass.simpleName}" }
        false
    }

private val autoUpdateLog = Logger.withTag("subscription-auto-update")

/** Periodic adapter around the testable [SubscriptionRefreshCoordinator]. */
@HiltWorker
class SubscriptionAutoUpdateWorker
    @AssistedInject
    internal constructor(
        @Assisted appContext: Context,
        @Assisted workerParams: WorkerParameters,
        private val coordinator: SubscriptionRefreshCoordinator,
    ) : CoroutineWorker(appContext, workerParams) {
        private val log = Logger.withTag("subscription-auto-update")

        override suspend fun doWork(): Result =
            runCatching { coordinator.refreshAll() }
                .fold(
                    onSuccess = { result ->
                        when (result) {
                            SubscriptionRefreshRunResult.SUCCESS -> Result.success()
                            SubscriptionRefreshRunResult.RETRY -> Result.retry()
                        }
                    },
                    onFailure = { error ->
                        log.w(error) { "subscription auto-update worker threw" }
                        Result.retry()
                    },
                )

        companion object {
            const val UNIQUE_WORK_NAME = "ripdpi.subscription.auto-update"

            fun enqueuePeriodic(
                context: Context,
                groups: List<ProxyGroup>,
                nowMillis: Long,
            ) {
                val workManager = WorkManager.getInstance(context)
                val eligible = eligibleSubscriptions(groups, nowMillis)
                if (eligible.isEmpty()) {
                    Logger.withTag("subscription-auto-update").d {
                        "no auto-updating subscriptions; cancelling periodic work"
                    }
                    workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
                    return
                }
                val constraints =
                    Constraints
                        .Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                val request =
                    PeriodicWorkRequestBuilder<SubscriptionAutoUpdateWorker>(
                        autoUpdateIntervalMinutes(groups, nowMillis),
                        TimeUnit.MINUTES,
                    ).setConstraints(constraints).build()
                workManager.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            }
        }
    }
