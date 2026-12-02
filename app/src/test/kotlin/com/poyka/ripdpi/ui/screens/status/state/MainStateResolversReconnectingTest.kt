package com.poyka.ripdpi.ui.screens.status.state

import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import com.poyka.ripdpi.ui.feature.home.buildHardKillSwitchUiState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers the AppStatus.Reconnecting branches added to the home-screen resolvers,
 * which drive what the user sees during a boot/LMK resume.
 */
class MainStateResolversReconnectingTest {
    @Test
    fun `Android lockdown owns disconnect while the VPN retains traffic`() {
        val lockdown =
            buildHardKillSwitchUiState(
                snapshot =
                    AndroidHardKillSwitchSnapshot(
                        status = AndroidHardKillSwitchStatus.ENABLED,
                        alwaysOn = true,
                        lockdown = true,
                    ),
                configuredMode = Mode.Proxy,
                activeMode = Mode.VPN,
                appStatus = AppStatus.Blocked,
                stringResolver = FakeStringResolver(),
            )
        org.junit.Assert.assertTrue(lockdown.blocksDisconnect)
    }

    @Test
    fun `reconnecting surfaces as connecting while the runtime is not yet connected`() {
        assertEquals(
            ConnectionState.Connecting,
            resolveEffectiveConnectionState(AppStatus.Reconnecting, ConnectionState.Disconnected),
        )
        assertEquals(
            ConnectionState.Connecting,
            resolveEffectiveConnectionState(AppStatus.Reconnecting, ConnectionState.Error),
        )
    }

    @Test
    fun `a retained VPN always offers stop including after reopening Home`() {
        for (observed in ConnectionState.entries) {
            val state = resolveEffectiveConnectionState(AppStatus.Blocked, observed)
            assertEquals(ConnectionState.Error, state)
            assertEquals(MainPrimaryConnectionAction.STOP, resolvePrimaryConnectionAction(state, AppStatus.Blocked))
        }
    }

    @Test
    fun `reconnecting yields to a runtime that has already connected`() {
        assertEquals(
            ConnectionState.Connected,
            resolveEffectiveConnectionState(AppStatus.Reconnecting, ConnectionState.Connected),
        )
    }

    @Test
    fun `primary action during reconnect stops via the effective connecting state`() {
        // The real path: appStatus Reconnecting -> effective Connecting -> STOP (cancel).
        assertEquals(
            MainPrimaryConnectionAction.STOP,
            resolvePrimaryConnectionAction(ConnectionState.Connecting, AppStatus.Reconnecting),
        )
    }

    @Test
    fun `reconnecting never resolves to a start action even on the defensive disconnected path`() {
        // Exhaustiveness/defensive arm: must group with Running (STOP), never START.
        assertEquals(
            MainPrimaryConnectionAction.STOP,
            resolvePrimaryConnectionAction(ConnectionState.Disconnected, AppStatus.Reconnecting),
        )
        assertEquals(
            MainPrimaryConnectionAction.STOP,
            resolvePrimaryConnectionAction(ConnectionState.Error, AppStatus.Reconnecting),
        )
    }
}
