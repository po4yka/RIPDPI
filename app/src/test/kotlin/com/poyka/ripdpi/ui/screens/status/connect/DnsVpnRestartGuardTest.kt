package com.poyka.ripdpi.ui.screens.status.connect

import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.activities.FakeRunningServiceReconnect
import com.poyka.ripdpi.activities.FakeServiceController
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.settings.StrategyConfigApplyResult
import com.poyka.ripdpi.ui.screens.connection.state.applySavedConfigDraftToRunningService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DnsVpnRestartGuardTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val doqSettings =
        AppSettingsSerializer.defaultValue
            .toBuilder()
            .setDnsMode(DnsModeEncrypted)
            .setEncryptedDnsProtocol(EncryptedDnsProtocolDoq)
            .build()

    @Test
    fun `config save preserves running service when vpn doq cannot restart`() =
        runTest {
            val controller = FakeServiceController()
            val reconnect = FakeRunningServiceReconnect()
            var rejected = 0

            applySavedConfigDraftToRunningService(
                draft = ConnectionDraft(mode = Mode.VPN),
                appSettingsRepository = FakeAppSettingsRepository(doqSettings),
                serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.Proxy),
                reconnectCoordinator = reconnect,
                onReconnectFailure = { error("Unexpected reconnect failure") },
                onUnsupportedVpnDns = { rejected++ },
            )

            assertEquals(1, rejected)
            assertTrue(reconnect.requestedModes.isEmpty())
            assertEquals(0, controller.stopCount)
            assertTrue(controller.startedModes.isEmpty())
        }

    @Test
    fun `strategy save reports unsupported vpn dns before stopping service`() =
        runTest {
            val controller = FakeServiceController()
            val reconnect = FakeRunningServiceReconnect()
            var rejected = 0
            val actions =
                MainStrategyConfigApplyActions(
                    scope = this,
                    appSettingsRepository = FakeAppSettingsRepository(doqSettings),
                    currentSettings = { doqSettings },
                    serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN),
                    reconnectCoordinator = reconnect,
                    onReconnectFailure = { error("Unexpected reconnect failure") },
                    onUnsupportedVpnDns = { rejected++ },
                )

            assertEquals(
                StrategyConfigApplyResult.UnsupportedVpnDns,
                actions.applySavedStrategyConfig(
                    com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest
                        .CurrentSaved(Mode.VPN),
                ),
            )
            assertEquals(0, rejected)
            assertTrue(reconnect.requestedModes.isEmpty())
            assertEquals(0, controller.stopCount)
        }

    @Test
    fun `strategy restart rechecks persisted dns before stopping service`() =
        runTest {
            val controller = FakeServiceController()
            val reconnect = FakeRunningServiceReconnect()
            var rejected = 0
            val actions =
                MainStrategyConfigApplyActions(
                    scope = this,
                    appSettingsRepository = FakeAppSettingsRepository(doqSettings),
                    currentSettings = { AppSettingsSerializer.defaultValue },
                    serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN),
                    reconnectCoordinator = reconnect,
                    onReconnectFailure = { error("Unexpected reconnect failure") },
                    onUnsupportedVpnDns = { rejected++ },
                )

            assertEquals(
                StrategyConfigApplyResult.RestartingActiveService,
                actions.applySavedStrategyConfig(
                    com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest
                        .CurrentSaved(Mode.VPN),
                ),
            )
            runCurrent()
            assertEquals(1, rejected)
            assertTrue(reconnect.requestedModes.isEmpty())
            assertEquals(0, controller.stopCount)
        }
}
