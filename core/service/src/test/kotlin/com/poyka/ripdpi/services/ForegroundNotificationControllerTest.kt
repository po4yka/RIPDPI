package com.poyka.ripdpi.services

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.runtime.state.PauseIntent
import com.poyka.ripdpi.data.runtime.state.PausePhase
import com.poyka.ripdpi.data.status.startAction
import com.poyka.ripdpi.data.status.stopAction
import com.poyka.ripdpi.service.lifecycle.alert.ConnectionNotificationTarget
import com.poyka.ripdpi.service.lifecycle.controller.notificationStopAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ForegroundNotificationControllerTest {
    private val service: Service = Robolectric.buildService(FixtureService::class.java).create().get()
    private var telemetry = ServiceTelemetrySnapshot(serviceStartedAt = 7L)
    private var paused: PauseIntent? = null
    private val controller =
        ForegroundNotificationController(
            service = service,
            target = ConnectionNotificationTarget.Vpn,
            telemetry = { telemetry },
            pauseIntent = { paused },
            pausedNotification = { pausedNotification(service, it, ConnectionNotificationTarget.Vpn.channelId) },
        )

    private val posted: Notification?
        get() =
            shadowOf(service.getSystemService(android.app.NotificationManager::class.java))
                .getNotification(ConnectionNotificationTarget.Vpn.notificationId)

    private val title: String?
        get() = posted?.extras?.getString(Notification.EXTRA_TITLE)

    @Test
    fun `sticky redelivery reports reconnecting and a fresh start reports connecting`() {
        controller.onCommandAccepted(null)
        assertEquals("Reconnecting…", shadowOf(service).lastForegroundNotification.title())

        controller.onCommandAccepted(startAction)
        assertEquals("Connecting…", shadowOf(service).lastForegroundNotification.title())
    }

    @Test
    fun `a repeated command and a policy refresh keep live state`() {
        controller.onCommandAccepted(startAction)
        controller.update(TunnelStats(), interactive = true)

        controller.onCommandAccepted(startAction)
        assertEquals("Connected · VPN", shadowOf(service).lastForegroundNotification.title())

        controller.refresh()
        assertEquals("Connected · VPN", shadowOf(service).lastForegroundNotification.title())
    }

    @Test
    fun `screen off skips traffic refreshes but publishes state changes`() {
        controller.onCommandAccepted(startAction)
        controller.update(TunnelStats(txBytes = 1L), interactive = false)
        assertEquals("Connected · VPN", title)
        val published = posted

        controller.update(TunnelStats(txBytes = 2L), interactive = false)
        assertTrue(published === posted)

        telemetry = telemetry.copy(relayFailed = true)
        controller.update(TunnelStats(txBytes = 3L), interactive = false)
        assertEquals("Connected · VPN · warning", title)
    }

    @Test
    fun `stop shows stopping without a stop action and telemetry returns only after a rejected stop`() {
        controller.onCommandAccepted(startAction)
        controller.update(TunnelStats(), interactive = true)

        controller.onCommandAccepted(notificationStopAction)
        val stopping = shadowOf(service).lastForegroundNotification
        assertEquals("Stopping…", stopping.title())
        assertEquals(0, stopping.actions?.size ?: 0)

        controller.update(TunnelStats(), interactive = true)
        assertEquals("Stopping…", shadowOf(service).lastForegroundNotification.title())
        assertTrue(title != "Connected · VPN")

        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        controller.update(TunnelStats(), interactive = true)
        assertEquals("Connected · VPN", title)
    }

    @Test
    fun `telemetry cannot overwrite a paused notification`() {
        paused = pauseIntent()
        controller.showPaused(paused!!)
        val pausedTitle = shadowOf(service).lastForegroundNotification.title()

        controller.update(TunnelStats(), interactive = true)
        controller.onCommandAccepted(startAction)

        assertEquals(pausedTitle, shadowOf(service).lastForegroundNotification.title())
        assertTrue(title != "Connected · VPN")
    }

    @Test
    fun `a restart after the session ended does not show the old connection`() {
        controller.onCommandAccepted(startAction)
        controller.update(TunnelStats(), interactive = true)

        telemetry = telemetry.copy(serviceStartedAt = null)
        controller.onCommandAccepted(startAction)

        assertEquals("Connecting…", shadowOf(service).lastForegroundNotification.title())
    }

    @Test
    fun `a failure that keeps the service alive shows it with a way to stop`() {
        controller.onCommandAccepted(startAction)
        controller.update(TunnelStats(), interactive = true)
        controller.onCommandAccepted(notificationStopAction)

        telemetry = telemetry.copy(serviceStartedAt = null)
        controller.onConnectionFailed()

        assertEquals("Connection lost", title)
        assertEquals(1, posted?.actions?.size)
    }

    @Test
    fun `a stale stop and a policy refresh keep the pause notification`() {
        paused = pauseIntent()
        controller.showPaused(paused!!)
        val pausedTitle = shadowOf(service).lastForegroundNotification.title()

        controller.onCommandAccepted(notificationStopAction)
        assertEquals(pausedTitle, shadowOf(service).lastForegroundNotification.title())

        controller.refresh()
        assertEquals(pausedTitle, shadowOf(service).lastForegroundNotification.title())
    }

    @Test
    fun `service entry does not change state before a command is accepted`() {
        controller.onCommandAccepted(startAction)
        telemetry = telemetry.copy(serviceStartedAt = null)
        controller.onConnectionFailed()

        controller.refresh()

        assertEquals("Connection lost", shadowOf(service).lastForegroundNotification.title())
    }

    @Test
    fun `cleanup text survives a refresh after the pause authority clears`() {
        controller.showPaused(pauseIntent())
        val pausedTitle = shadowOf(service).lastForegroundNotification.title()

        controller.refresh()

        assertEquals(pausedTitle, shadowOf(service).lastForegroundNotification.title())
    }

    @Test
    fun `a failure after close leaves no notification behind`() {
        controller.onCommandAccepted(startAction)

        controller.close()
        controller.onConnectionFailed()

        assertNull(posted)
    }

    @Test
    fun `an idle telemetry poll keeps the last traffic`() {
        controller.onCommandAccepted(startAction)
        controller.update(TunnelStats(rxBytes = 500L), interactive = true)

        controller.update(TunnelStats(), interactive = true)

        assertEquals("500 B received · 0 B sent", posted?.extras?.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a rejected in-app stop keeps the current state`() {
        var allowed = false
        val guarded =
            ForegroundNotificationController(
                service = service,
                target = ConnectionNotificationTarget.Vpn,
                telemetry = { telemetry },
                pauseIntent = { paused },
                pausedNotification = { pausedNotification(service, it, ConnectionNotificationTarget.Vpn.channelId) },
                allowsStop = { allowed },
            )
        guarded.onCommandAccepted(null)

        guarded.onCommandAccepted(stopAction)
        assertEquals("Reconnecting…", shadowOf(service).lastForegroundNotification.title())

        allowed = true
        guarded.onCommandAccepted(stopAction)
        assertEquals("Stopping…", shadowOf(service).lastForegroundNotification.title())
    }

    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)

    private fun pauseIntent() =
        PauseIntent(
            generation = 1L,
            token = "fixture",
            mode = "vpn",
            createdWallMillis = 0L,
            createdElapsedMillis = 0L,
            deadlineWallMillis = 60_000L,
            deadlineElapsedMillis = 60_000L,
            bootCount = 1,
            phase = PausePhase.Paused,
            failure = null,
        )

    class FixtureService : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
    }
}
