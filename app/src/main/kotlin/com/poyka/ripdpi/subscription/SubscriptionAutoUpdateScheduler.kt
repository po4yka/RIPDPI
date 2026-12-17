package com.poyka.ripdpi.subscription

import android.content.Context
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.platform.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Keeps the Android work scheduler outside the import ViewModel. */
class SubscriptionAutoUpdateScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val repository: ProxyGroupRepository,
        private val clock: AppClock,
    ) {
        fun schedule(groups: List<ProxyGroup>) {
            SubscriptionAutoUpdateWorker.enqueuePeriodic(context, groups, clock.wallMillis())
        }

        suspend fun scheduleStoredAndFollow(scope: CoroutineScope) {
            val groups = repository.list()
            schedule(groups)
            scope.launch {
                followSubscriptionAutoUpdates(repository.groups(), groups, clock::wallMillis, ::schedule)
            }
        }
    }
