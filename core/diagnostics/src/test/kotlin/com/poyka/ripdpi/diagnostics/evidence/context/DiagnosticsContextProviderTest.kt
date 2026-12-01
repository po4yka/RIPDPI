package com.poyka.ripdpi.diagnostics.evidence.context

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.DefaultServiceStateStore
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.setStrategyChains
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsContextProviderTest {
    @Test
    fun `provider captures app device and service context`() =
        runTest {
            val json = diagnosticsTestJson()
            val profileCatalog = diagnosticsProfileCatalog(json)
            val settingsRepository = diagnosticsSettingsRepository()
            val serviceStateStore: ServiceStateStore =
                DefaultServiceStateStore().apply {
                    setStatus(AppStatus.Running, Mode.VPN)
                    updateTelemetry(
                        ServiceTelemetrySnapshot(
                            mode = Mode.VPN,
                            status = AppStatus.Running,
                            restartCount = 3,
                            updatedAt = 10L,
                        ),
                    )
                }

            val provider =
                AndroidDiagnosticsContextProvider(
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = settingsRepository,
                    profileCatalog = profileCatalog,
                    serviceStateStore = serviceStateStore,
                )

            val context = provider.captureContext()

            assertEquals("Running", context.service.serviceStatus)
            assertEquals("Default", context.service.selectedProfileName)
            assertEquals("split", context.service.desyncMethod)
            assertTrue(context.device.appVersionName.isNotBlank())
            assertTrue(context.device.model.isNotBlank())
            assertTrue(context.permissions.vpnPermissionState in setOf("enabled", "disabled"))
            assertTrue(context.environment.networkMeteredState in setOf("enabled", "disabled", "unknown"))
        }

    @Test
    fun `booleanState returns unknown for null`() {
        assertEquals("unknown", booleanState(null))
        assertEquals("enabled", booleanState(true))
        assertEquals("disabled", booleanState(false))
    }

    @Test
    fun `provider captures blocked host telemetry details in service context`() =
        runTest {
            val json = diagnosticsTestJson()
            val profileCatalog = diagnosticsProfileCatalog(json)
            val settingsRepository = diagnosticsSettingsRepository()
            val serviceStateStore: ServiceStateStore =
                DefaultServiceStateStore().apply {
                    setStatus(AppStatus.Running, Mode.VPN)
                    updateTelemetry(
                        ServiceTelemetrySnapshot(
                            mode = Mode.VPN,
                            status = AppStatus.Running,
                            restartCount = 3,
                            updatedAt = 10L,
                            proxyTelemetry =
                                NativeRuntimeSnapshot(
                                    source = "proxy",
                                    autolearnEnabled = true,
                                    learnedHostCount = 4,
                                    penalizedHostCount = 2,
                                    blockedHostCount = 1,
                                    lastBlockSignal = "tcp_reset",
                                    lastBlockProvider = "rkn",
                                    lastAutolearnHost = "blocked.example",
                                    lastAutolearnGroup = 2,
                                    lastAutolearnAction = "host_blocked",
                                ),
                            proxyTelemetryStatus =
                                RuntimeTelemetryStatus(state = RuntimeTelemetryState.Snapshot),
                        ),
                    )
                }

            val provider =
                AndroidDiagnosticsContextProvider(
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = settingsRepository,
                    profileCatalog = profileCatalog,
                    serviceStateStore = serviceStateStore,
                )

            val context = provider.captureContext()

            assertEquals("enabled", context.service.hostAutolearnEnabled)
            assertEquals(4, context.service.learnedHostCount)
            assertEquals(2, context.service.penalizedHostCount)
            assertEquals(1, context.service.blockedHostCount)
            assertEquals("tcp_reset", context.service.lastBlockSignal)
            assertEquals("rkn", context.service.lastBlockProvider)
            assertEquals("blocked.example", context.service.lastAutolearnHost)
            assertEquals("2", context.service.lastAutolearnGroup)
            assertEquals("host_blocked", context.service.lastAutolearnAction)
        }

    @Test
    fun `provider reports unavailable autolearn when running proxy telemetry has no snapshot`() =
        runTest {
            val json = diagnosticsTestJson()
            listOf(
                RuntimeTelemetryState.NoData to RuntimeTelemetryStatus.NoData,
                RuntimeTelemetryState.EngineError to
                    RuntimeTelemetryStatus(
                        state = RuntimeTelemetryState.EngineError,
                        message = "poll failed",
                    ),
            ).forEach { (expectedState, telemetryStatus) ->
                val provider =
                    AndroidDiagnosticsContextProvider(
                        context = RuntimeEnvironment.getApplication(),
                        appSettingsRepository = diagnosticsSettingsRepository(hostAutolearnEnabled = true),
                        profileCatalog = diagnosticsProfileCatalog(json),
                        serviceStateStore =
                            DefaultServiceStateStore().apply {
                                setStatus(AppStatus.Running, Mode.VPN)
                                updateTelemetry(
                                    ServiceTelemetrySnapshot(
                                        mode = Mode.VPN,
                                        status = AppStatus.Running,
                                        proxyTelemetry = NativeRuntimeSnapshot.idle(source = "proxy"),
                                        proxyTelemetryStatus = telemetryStatus,
                                        updatedAt = 81L,
                                    ),
                                )
                            },
                    )

                val service = provider.captureContext().service
                assertEquals("unavailable", service.hostAutolearnEnabled)
                assertEquals("unavailable", service.lastAutolearnAction)
                assertEquals(expectedState.wireValue, service.proxy?.state)
            }
        }

    @Test
    fun `provider reports none for halted service with idle runtime snapshots`() =
        runTest {
            val provider =
                diagnosticsProvider(
                    serviceStateStore =
                        DefaultServiceStateStore().apply {
                            setStatus(AppStatus.Halted, Mode.VPN)
                            updateTelemetry(
                                ServiceTelemetrySnapshot(
                                    mode = Mode.VPN,
                                    status = AppStatus.Halted,
                                    proxyTelemetry = NativeRuntimeSnapshot.idle(source = "proxy"),
                                    tunnelTelemetry = NativeRuntimeSnapshot.idle(source = "tunnel"),
                                ),
                            )
                        },
                )

            val context = provider.captureContext()

            assertEquals("none", context.service.lastNativeErrorHeadline)
        }

    @Test
    fun `provider preserves native error headline for halted failed snapshot`() =
        runTest {
            val provider =
                diagnosticsProvider(
                    serviceStateStore =
                        DefaultServiceStateStore().apply {
                            setStatus(AppStatus.Halted, Mode.VPN)
                            updateTelemetry(
                                ServiceTelemetrySnapshot(
                                    mode = Mode.VPN,
                                    status = AppStatus.Halted,
                                    proxyTelemetry =
                                        NativeRuntimeSnapshot(
                                            source = "proxy",
                                            state = "running",
                                            health = "degraded",
                                            totalErrors = 1,
                                            lastError = "no supported socks auth method",
                                            lastFailureClass = "native_io",
                                        ),
                                ),
                            )
                        },
                )

            val context = provider.captureContext()

            assertEquals("no supported socks auth method", context.service.lastNativeErrorHeadline)
        }

    private fun diagnosticsProfileCatalog(json: Json) =
        FakeDiagnosticsHistoryStores().apply {
            profilesState.value =
                listOf(
                    DiagnosticProfileEntity(
                        id = "default",
                        name = "Default",
                        source = "bundled",
                        version = 1,
                        requestJson =
                            diagnosticsProfileRequestJson(
                                json = json,
                                profileId = "default",
                                displayName = "Default",
                            ),
                        updatedAt = 1L,
                    ),
                )
        }

    private fun diagnosticsSettingsRepository(hostAutolearnEnabled: Boolean = false): AppSettingsRepository =
        object : AppSettingsRepository {
            private val settingsState =
                MutableStateFlow(
                    AppSettings
                        .newBuilder()
                        .setRipdpiMode("vpn")
                        .setDiagnosticsActiveProfileId("default")
                        .setProxyIp("127.0.0.1")
                        .setProxyPort(1080)
                        .setHostAutolearnEnabled(hostAutolearnEnabled)
                        .setStrategyChains(
                            tcpSteps = listOf(TcpChainStepModel(TcpChainStepKind.Split, "host+1")),
                            udpSteps = emptyList(),
                        ).build(),
                )

            override val settings: Flow<AppSettings> = settingsState

            override suspend fun snapshot(): AppSettings = settingsState.value

            override suspend fun update(transform: AppSettings.Builder.() -> Unit) = Unit

            override suspend fun replace(settings: AppSettings) = Unit
        }

    private fun diagnosticsProvider(serviceStateStore: ServiceStateStore): AndroidDiagnosticsContextProvider {
        val json = diagnosticsTestJson()
        return AndroidDiagnosticsContextProvider(
            context = RuntimeEnvironment.getApplication(),
            appSettingsRepository = diagnosticsSettingsRepository(),
            profileCatalog = diagnosticsProfileCatalog(json),
            serviceStateStore = serviceStateStore,
        )
    }
}
