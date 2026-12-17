package com.poyka.ripdpi.services

import android.app.Notification
import android.content.Context
import androidx.core.content.ContextCompat
import com.poyka.ripdpi.core.service.R
import com.poyka.ripdpi.data.runtime.state.PauseIntent
import com.poyka.ripdpi.data.runtime.state.PausePhase
import com.poyka.ripdpi.service.lifecycle.alert.connectionNotificationBuilder
import java.util.Date

internal fun pausedNotification(
    context: Context,
    intent: PauseIntent,
    channel: String,
): Notification {
    val localizedContext = ContextCompat.getContextForLanguage(context)
    val deadline =
        android.text.format.DateFormat
            .getTimeFormat(localizedContext)
            .format(Date(intent.deadlineWallMillis))
    val content =
        localizedContext.getString(
            when (intent.phase) {
                PausePhase.Paused -> R.string.pause_notification_until
                PausePhase.CleanupPending, PausePhase.Releasing -> R.string.pause_notification_cleanup
                PausePhase.Resuming -> R.string.pause_notification_resuming
                PausePhase.Deferred -> R.string.pause_notification_deferred
            },
            deadline,
        )
    return connectionNotificationBuilder(context, channel)
        .setContentTitle(localizedContext.getString(R.string.pause_notification_title))
        .setContentText(content)
        .apply {
            if (intent.phase == PausePhase.Paused || intent.phase == PausePhase.Deferred) {
                addAction(
                    R.drawable.ic_notification,
                    localizedContext.getString(R.string.pause_notification_resume),
                    TimedPauseController.pendingIntent(context, intent, TimedPauseController.PauseResumeAction),
                )
            }
        }.addAction(
            R.drawable.ic_notification,
            localizedContext.getString(R.string.notification_stop),
            TimedPauseController.pendingIntent(context, intent, TimedPauseController.PauseStopAction),
        ).build()
}
