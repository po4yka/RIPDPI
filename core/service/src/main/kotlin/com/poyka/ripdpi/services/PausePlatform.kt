package com.poyka.ripdpi.services

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.ApplicationExitInfo
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.poyka.ripdpi.core.service.R
import com.poyka.ripdpi.data.runtime.state.PauseIntent
import com.poyka.ripdpi.data.runtime.state.PausePhase
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.alert.connectionNotificationBuilder
import com.poyka.ripdpi.service.lifecycle.controller.bootRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.durableIntentGenerationExtra
import com.poyka.ripdpi.service.lifecycle.controller.packageReplacedRecoveryStartAction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.Date
import javax.inject.Inject

enum class PauseStart(
    internal val action: String,
) {
    UserResume(PauseRestoreAction),
    Boot(bootRecoveryStartAction),
    PackageReplaced(packageReplacedRecoveryStartAction),
}

interface PausePlatform {
    fun setBootEnabled(enabled: Boolean)

    fun schedule(
        intent: PauseIntent,
        remainingMillis: Long,
    )

    fun cancelAlarm(intent: PauseIntent)

    fun wasUserStopped(intent: PauseIntent): Boolean

    fun vpnConsentRequired(): Boolean

    fun startPausedService(
        intent: PauseIntent,
        reason: PauseStart,
    )
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class PausePlatformModule {
    @Binds abstract fun bindPausePlatform(platform: AndroidPausePlatform): PausePlatform
}

private const val RecentProcessExitLimit = 8

class AndroidPausePlatform
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : PausePlatform {
        override fun vpnConsentRequired(): Boolean = VpnService.prepare(context) != null

        override fun startPausedService(
            intent: PauseIntent,
            reason: PauseStart,
        ) {
            val command =
                Intent(context, Mode.fromString(intent.mode).serviceClass)
                    .setAction(reason.action)
                    .setData(pauseIdentity(intent))
            if (reason != PauseStart.UserResume) {
                command.putExtra(durableIntentGenerationExtra, intent.generation)
            }
            ContextCompat.startForegroundService(context, command)
        }

        override fun setBootEnabled(enabled: Boolean) {
            context.packageManager.setComponentEnabledSetting(
                android.content.ComponentName(context, PauseBootReceiver::class.java),
                if (enabled) {
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                },
                android.content.pm.PackageManager.DONT_KILL_APP,
            )
        }

        override fun schedule(
            intent: PauseIntent,
            remainingMillis: Long,
        ) {
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                Math.addExact(SystemClock.elapsedRealtime(), remainingMillis),
                pausePendingIntent(context, intent, PauseAlarmAction),
            )
        }

        override fun cancelAlarm(intent: PauseIntent) {
            context
                .getSystemService(AlarmManager::class.java)
                .cancel(pausePendingIntent(context, intent, PauseAlarmAction))
        }

        override fun wasUserStopped(intent: PauseIntent): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                context
                    .getSystemService(
                        ActivityManager::class.java,
                    ).getHistoricalProcessExitReasons(context.packageName, 0, RecentProcessExitLimit)
                    .any {
                        it.timestamp >= intent.createdWallMillis &&
                            it.reason == ApplicationExitInfo.REASON_USER_REQUESTED
                    }
    }

internal const val PauseRestoreAction = "com.poyka.ripdpi.pause.RESTORE"
internal const val PauseResumeAction = "com.poyka.ripdpi.pause.RESUME"
internal const val PauseStopAction = "com.poyka.ripdpi.pause.STOP"
internal const val PauseAlarmAction = "com.poyka.ripdpi.pause.DEADLINE"

internal fun pauseIdentity(intent: PauseIntent): Uri =
    Uri
        .Builder()
        .scheme("ripdpi-pause")
        .authority("local")
        .appendPath(intent.generation.toString())
        .appendPath(intent.token)
        .build()

internal fun pausePendingIntent(
    context: Context,
    intent: PauseIntent,
    action: String,
): PendingIntent =
    PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, PauseDeadlineReceiver::class.java).setAction(action).setData(pauseIdentity(intent)),
        PendingIntent.FLAG_IMMUTABLE,
    )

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
                    pausePendingIntent(context, intent, PauseResumeAction),
                )
            }
        }.addAction(
            R.drawable.ic_notification,
            localizedContext.getString(R.string.notification_stop),
            pausePendingIntent(context, intent, PauseStopAction),
        ).build()
}
