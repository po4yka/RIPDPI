package com.poyka.ripdpi.services

import com.poyka.ripdpi.activities.FakeAndroidHardKillSwitchStateStore
import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.activities.FakeServiceController
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.startup.AppStartupReadiness
import com.poyka.ripdpi.startup.AppStartupReadinessState
import com.poyka.ripdpi.startup.ReadyAppStartupReadiness
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuickTileControllerTest {
    @Test
    fun `start listening mirrors service status changes`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = FakeServiceController(),
                    serviceStateStore = serviceStateStore,
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            listeningScope.advanceUntilIdle()

            val running = serviceStateStore.telemetry.value
            serviceStateStore.updateTelemetry(
                running.copy(networkHandoverState = NetworkHandoverStates.WaitingForNetwork),
            )
            listeningScope.advanceUntilIdle()
            assertEquals(QuickTileVisualState.Reconnecting, host.renderedStates.last())
            serviceStateStore.updateTelemetry(running.copy(networkHandoverState = NetworkHandoverStates.RuntimeReady))
            listeningScope.advanceUntilIdle()
            assertEquals(QuickTileVisualState.Active, host.renderedStates.last())

            serviceStateStore.setStatus(AppStatus.Reconnecting, Mode.VPN)
            listeningScope.advanceUntilIdle()
            serviceStateStore.setStatus(AppStatus.Blocked, Mode.VPN)
            listeningScope.advanceUntilIdle()
            assertEquals(
                listOf(
                    QuickTileVisualState.Inactive,
                    QuickTileVisualState.Active,
                    QuickTileVisualState.Reconnecting,
                    QuickTileVisualState.Active,
                    QuickTileVisualState.Reconnecting,
                    QuickTileVisualState.Blocked,
                ),
                host.renderedStates,
            )
        }

    @Test
    fun `failed event shows failure toast and restores status`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = FakeServiceController(),
                    serviceStateStore = serviceStateStore,
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            serviceStateStore.emitFailed(Sender.VPN, FailureReason.NativeError("boom"))
            listeningScope.advanceUntilIdle()

            assertEquals(listOf("VPN"), host.failures)
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    @Test
    fun `LAN permission failure opens foreground recovery instead of a generic toast`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = FakeServiceController(),
                    serviceStateStore = serviceStateStore,
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            serviceStateStore.emitFailed(Sender.VPN, FailureReason.PermissionLost(LocalNetworkPermission))
            listeningScope.advanceUntilIdle()

            assertEquals(1, host.launchResolutionCount)
            assertTrue(host.failures.isEmpty())
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    @Test
    fun `click launches resolution instead of starting when permission is missing`() =
        runTest {
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = FakeServiceController(),
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host =
                FakeQuickTileHost(
                    vpnPermissionRequired = true,
                )
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, listeningScope)
            listeningScope.advanceUntilIdle()

            assertEquals(1, host.launchResolutionCount)
            assertEquals(
                listOf(
                    QuickTileVisualState.Inactive,
                    QuickTileVisualState.Active,
                    QuickTileVisualState.Unavailable,
                    QuickTileVisualState.Inactive,
                ),
                host.renderedStates,
            )
        }

    @Test
    fun `click starts configured mode when permissions are already satisfied`() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setRipdpiMode(Mode.Proxy.preferenceValue)
                    .build()
            val serviceController = FakeServiceController()
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(settings),
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, listeningScope)
            listeningScope.advanceUntilIdle()

            assertEquals(listOf(Mode.Proxy), serviceController.startedModes)
            assertEquals(0, host.launchResolutionCount)
        }

    @Test
    fun `click opens recovery before dispatch when configured mode needs local network permission`() =
        runTest {
            val serviceController = FakeServiceController()
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight =
                        ServiceStartPreflight {
                            LocalNetworkStartPreflightResult.LocalNetworkPermissionRequired
                        },
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))
            val actionScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, actionScope)
            controller.onStopListening()
            listeningScope.cancel()
            actionScope.advanceUntilIdle()

            assertTrue(serviceController.startedModes.isEmpty())
            assertEquals(1, host.launchResolutionCount)
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    @Test
    fun `click launches resolution when start is rejected by stale vpn permission`() =
        runTest {
            val serviceController =
                FakeServiceController().apply {
                    nextStartResult =
                        ServiceStartResult.Rejected(
                            mode = Mode.VPN,
                            reason = ServiceStartRejectionReason.VpnConsentMissing,
                        )
                }
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, listeningScope)
            listeningScope.advanceUntilIdle()

            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
            assertEquals(1, host.launchResolutionCount)
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    @Test
    fun `click shows start failure when foreground service start is rejected`() =
        runTest {
            val serviceController =
                FakeServiceController().apply {
                    nextStartResult =
                        ServiceStartResult.Rejected(
                            mode = Mode.Proxy,
                            reason = ServiceStartRejectionReason.ForegroundServiceBlocked("blocked"),
                        )
                }
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setRipdpiMode(Mode.Proxy.preferenceValue)
                    .build()
            val controller =
                QuickTileController(
                    appStartupReadiness = ReadyAppStartupReadiness,
                    appSettingsRepository = FakeAppSettingsRepository(settings),
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, listeningScope)
            listeningScope.advanceUntilIdle()

            assertEquals(listOf("Proxy"), host.failures)
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    @Test
    fun `Android lockdown prevents a tile stop until the retained VPN can disconnect`() =
        runTest {
            val serviceController = FakeServiceController()
            val hardKillSwitch = FakeAndroidHardKillSwitchStateStore()
            hardKillSwitch.update(AndroidHardKillSwitchSnapshot(status = AndroidHardKillSwitchStatus.ENABLED))
            val controller =
                QuickTileController(
                    ReadyAppStartupReadiness,
                    FakeAppSettingsRepository(),
                    serviceController,
                    FakeServiceStateStore(AppStatus.Blocked to Mode.VPN),
                    AllowedServiceStartPreflight,
                    hardKillSwitch,
                )
            val host = FakeQuickTileHost()
            controller.onStartListening(host, backgroundScope)
            runCurrent()
            controller.onClick(host, backgroundScope)
            runCurrent()
            assertEquals(0, serviceController.stopCount)
            assertEquals(QuickTileVisualState.Blocked, host.renderedStates.last())
            assertTrue(host.managed)
            hardKillSwitch.update(AndroidHardKillSwitchSnapshot(status = AndroidHardKillSwitchStatus.NOT_ENABLED))
            runCurrent()
            assertEquals(false, host.managed)
            controller.onClick(host, backgroundScope)
            runCurrent()
            assertEquals(1, serviceController.stopCount)
        }

    @Test
    fun `click stops service when runtime is active`() =
        runTest {
            for (status in listOf(AppStatus.Running, AppStatus.Blocked)) {
                val serviceController = FakeServiceController()
                val controller =
                    QuickTileController(
                        appStartupReadiness = MutableAppStartupReadiness(AppStartupReadinessState.Failed),
                        appSettingsRepository = FakeAppSettingsRepository(),
                        serviceController = serviceController,
                        serviceStateStore = FakeServiceStateStore(status to Mode.VPN),
                        hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                        serviceStartPreflight = AllowedServiceStartPreflight,
                    )
                val host = FakeQuickTileHost()
                val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

                controller.onStartListening(host = host, scope = listeningScope)
                listeningScope.advanceUntilIdle()
                controller.onClick(host, listeningScope)
                listeningScope.advanceUntilIdle()

                assertEquals(1, serviceController.stopCount)
                assertTrue(serviceController.startedModes.isEmpty())
            }
        }

    @Test
    fun `click routes pending startup through readiness gated activity`() =
        runTest {
            val serviceController = FakeServiceController()
            val controller =
                QuickTileController(
                    appStartupReadiness = MutableAppStartupReadiness(AppStartupReadinessState.Pending),
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, listeningScope)
            listeningScope.advanceUntilIdle()

            assertTrue(serviceController.startedModes.isEmpty())
            assertEquals(1, host.launchResolutionCount)
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    @Test
    fun `click routes failed startup through recovery activity`() =
        runTest {
            val serviceController = FakeServiceController()
            val controller =
                QuickTileController(
                    appStartupReadiness = MutableAppStartupReadiness(AppStartupReadinessState.Failed),
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(),
                    hardKillSwitch = FakeAndroidHardKillSwitchStateStore(AndroidHardKillSwitchSnapshot()),
                    serviceStartPreflight = AllowedServiceStartPreflight,
                )
            val host = FakeQuickTileHost()
            val listeningScope = TestScope(StandardTestDispatcher(testScheduler))

            controller.onStartListening(host = host, scope = listeningScope)
            listeningScope.advanceUntilIdle()
            controller.onClick(host, listeningScope)
            listeningScope.advanceUntilIdle()

            assertTrue(serviceController.startedModes.isEmpty())
            assertEquals(1, host.launchResolutionCount)
            assertEquals(QuickTileVisualState.Inactive, host.renderedStates.last())
        }

    private class MutableAppStartupReadiness(
        initial: AppStartupReadinessState,
    ) : AppStartupReadiness {
        override val readiness: StateFlow<AppStartupReadinessState> = MutableStateFlow(initial)

        override fun retryRecovery() = Unit
    }

    private data object AllowedServiceStartPreflight : ServiceStartPreflight {
        override suspend fun check(mode: Mode): LocalNetworkStartPreflightResult =
            LocalNetworkStartPreflightResult.Allowed
    }

    private class FakeQuickTileHost(
        private val vpnPermissionRequired: Boolean = false,
    ) : QuickTileHost {
        val renderedStates = mutableListOf<QuickTileVisualState>()
        var managed = false
        val failures = mutableListOf<String>()
        var launchResolutionCount: Int = 0

        override fun renderTileState(
            state: QuickTileVisualState,
            managedByAndroid: Boolean,
        ) {
            managed = managedByAndroid
            renderedStates += state
        }

        override fun showStartFailure(senderName: String) {
            failures += senderName
        }

        override fun launchStartResolution() {
            launchResolutionCount += 1
        }

        override fun vpnPermissionRequired(): Boolean = vpnPermissionRequired
    }
}
