package com.poyka.ripdpi.service.check.acceptance

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.network.AuthoritativeVpnUnderlayObservationProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.network.NetworkPathObservation
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeBackgroundSurvivalPhase
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeBackgroundSurvivalReason
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeEvidence
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.relay.health.RelayCapabilityProbe
import com.poyka.ripdpi.service.relay.health.RelayProbeFailure
import com.poyka.ripdpi.service.relay.health.RelayTcpProbe
import com.poyka.ripdpi.service.relay.health.RelayTcpProbeResult
import com.poyka.ripdpi.service.relay.health.RelayUdpAssociateProbe
import com.poyka.ripdpi.service.relay.health.RelayUdpPayloadControlOutcome
import com.poyka.ripdpi.service.relay.health.RelayUdpPayloadFamily
import com.poyka.ripdpi.service.relay.health.RelayUdpPayloadFamilyHealthEvidence
import com.poyka.ripdpi.service.relay.health.RelayUdpPayloadHealthEvidence
import com.poyka.ripdpi.service.relay.health.RelayUdpPayloadHealthProbe
import com.poyka.ripdpi.service.relay.health.RelayUdpPayloadHealthVerdict
import com.poyka.ripdpi.service.relay.health.RelayUdpProbeResult
import com.poyka.ripdpi.service.testsupport.TestServiceStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.InetSocketAddress

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RemoteDeviceAcceptanceGateLifecycleTest {
    @Test
    fun `cancelled gate run persists cleanup under real cancellation`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = false)
            val gate = gate(serviceState = serviceState, screen = screen, writer = writer)

            gate.start(backgroundScope)
            runCurrent()
            gate.start(backgroundScope)
            runCurrent()

            assertTrue(
                writer.events.any { event ->
                    event.reason == DeviceRuntimeBackgroundSurvivalReason.Cancelled
                },
            )
        }

    @Test
    fun `cancelled gate run without active dwell persists run cancellation`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = true)
            val gate = gate(serviceState = serviceState, screen = screen, writer = writer)

            gate.start(backgroundScope)
            runCurrent()
            gate.start(backgroundScope)
            runCurrent()

            assertEquals(1, writer.cancelledRuns.size)
        }

    @Test
    fun `cancellation during baseline terminalizes the pending run`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter(cancelAfterBegin = true)
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = true)
            val gate = gate(serviceState = serviceState, screen = screen, writer = writer)

            gate.start(backgroundScope)
            runCurrent()

            assertEquals(1, writer.begunRuns.size)
            assertEquals(writer.begunRuns, writer.cancelledRuns)
        }

    @Test
    fun `blocked cancellation write times out and leaves run for startup recovery`() =
        runTest {
            val cancellationStarted = CompletableDeferred<Unit>()
            val releaseCancellation = CompletableDeferred<Unit>()
            val writer =
                RecordingRemoteDeviceAcceptanceEvidenceWriter(
                    cancellationStarted = cancellationStarted,
                    releaseCancellation = releaseCancellation,
                )
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = true)
            val gate =
                gate(
                    serviceState = serviceState,
                    screen = screen,
                    writer = writer,
                    cancellationPersistenceTimeoutMs = 100L,
                )

            gate.start(backgroundScope)
            runCurrent()
            gate.start(backgroundScope)
            runCurrent()
            cancellationStarted.await()

            advanceTimeBy(99L)
            runCurrent()
            assertEquals(1, writer.begunRuns.size)

            advanceTimeBy(1L)
            runCurrent()

            assertEquals(2, writer.begunRuns.size)
            assertTrue(writer.cancelledRuns.isEmpty())
            assertFalse(releaseCancellation.isCompleted)
        }

    @Test
    fun `remote acceptance recovery warnings are fixed categories`() {
        val canary = "secret-cancellation-canary"

        RemoteAcceptanceRecoveryWarning.entries.forEach { warning ->
            val message = remoteAcceptanceRecoveryWarning(warning)
            assertFalse(message.contains(canary))
            assertFalse(message.contains("Throwable"))
            assertFalse(message.contains("Exception"))
        }
    }

    @Test
    fun `short screen-off dwell is retained as terminal incomplete evidence`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = false)
            val gate =
                gate(
                    serviceState = serviceState,
                    screen = screen,
                    writer = writer,
                    screenOffDwellMs = 300_000L,
                )

            gate.start(backgroundScope)
            runCurrent()
            screen.setInteractive(true)
            runCurrent()

            val step =
                gate.report.value.steps
                    .single { it.id == StepScreenOff }
            assertEquals(RemoteDeviceAcceptanceStatus.Incomplete, step.status)
            assertEquals("background_dwell_too_short", step.errorClass)
            assertTrue(requireNotNull(step.durationMs) >= 0L)
        }

    @Test
    fun `post-await service restart records failure instead of pass`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L, serviceStartedAt = 10L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = false)
            val gate = gate(serviceState = serviceState, screen = screen, writer = writer)

            gate.start(backgroundScope)
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 2L, serviceStartedAt = 10L))
            runCurrent()
            serviceState.updateTelemetry(
                runningRealitySnapshot(
                    updatedAt = 3L,
                    serviceStartedAt = 20L,
                    restartCount = 1,
                    tunnelTxBytes = 64L,
                ),
            )
            runCurrent()

            val terminal = writer.events.last()
            assertEquals(DeviceRuntimeBackgroundSurvivalReason.ServiceRestarted, terminal.reason)
            assertFalse(writer.events.any { it.reason == null && it.counterDelta?.hasForwarding == true })
        }

    @Test
    fun `post-await screen transition records inconclusive instead of pass`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = false)
            val gate = gate(serviceState = serviceState, screen = screen, writer = writer)

            gate.start(backgroundScope)
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 2L))
            runCurrent()
            screen.setInteractive(true)
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 3L, tunnelTxBytes = 64L))
            runCurrent()

            val terminal = writer.events.last()
            assertEquals(DeviceRuntimeBackgroundSurvivalReason.ScreenStateChanged, terminal.reason)
            assertFalse(writer.events.any { it.reason == null && it.counterDelta?.hasForwarding == true })
        }

    @Test
    fun `after-wake state change after baseline records terminal instead of returning`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = false)
            val gate =
                gate(
                    serviceState = serviceState,
                    screen = screen,
                    writer = writer,
                    mutateWhen = { screen.isInteractive.value },
                    onTcpProbe = { screen.setInteractive(false) },
                )

            gate.start(backgroundScope)
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 2L))
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 3L, tunnelTxBytes = 64L))
            runCurrent()
            screen.setInteractive(true)
            runCurrent()

            val terminal = writer.events.last()
            assertEquals(DeviceRuntimeBackgroundSurvivalPhase.AfterWake, terminal.phase)
            assertEquals(DeviceRuntimeBackgroundSurvivalReason.ScreenStateChanged, terminal.reason)
            assertFalse(
                writer.events.any { event ->
                    event.phase == DeviceRuntimeBackgroundSurvivalPhase.AfterWake &&
                        event.reason == null
                },
            )
        }

    @Test
    fun `repeated observations after terminal do not start a second dwell in same run`() =
        runTest {
            val writer = RecordingRemoteDeviceAcceptanceEvidenceWriter()
            val serviceState = runningServiceState(updatedAt = 1L)
            val screen = MutableRemoteAcceptanceScreenStateObserver(interactive = false)
            val gate =
                gate(
                    serviceState = serviceState,
                    screen = screen,
                    writer = writer,
                    baselinePasses = false,
                )

            gate.start(backgroundScope)
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 2L))
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 3L, tunnelTxBytes = 64L))
            runCurrent()
            serviceState.updateTelemetry(runningRealitySnapshot(updatedAt = 4L, tunnelTxBytes = 96L))
            runCurrent()

            assertEquals(
                1,
                writer.events.count { it.phase == DeviceRuntimeBackgroundSurvivalPhase.ScreenOffStarted },
            )
            assertTrue(writer.events.any { it.reason == DeviceRuntimeBackgroundSurvivalReason.PostActionProbeFailed })
        }

    @Test
    fun `fresh telemetry timeout covers the five second poll interval`() {
        assertTrue(RemoteAcceptanceTelemetryFreshTimeoutMs >= 6_000L)
    }

    @Test
    fun `redacted render refreshes the latest recovery receipt`() {
        var receipt = RemoteDeviceRecoveryReceipt(generation = PresentReceiptValue, startOrigin = "boot")
        val gate =
            gate(
                serviceState = runningServiceState(updatedAt = 1L),
                screen = MutableRemoteAcceptanceScreenStateObserver(interactive = true),
                writer = RecordingRemoteDeviceAcceptanceEvidenceWriter(),
                recoveryReceiptSource = RemoteDeviceRecoveryReceiptSource { receipt },
            )

        receipt = receipt.copy(userUnlocked = "enabled", timeToTun = "under_1s")
        val rendered = gate.renderRedactedReport()

        assertTrue(rendered.contains("\"userUnlocked\": \"enabled\""))
        assertTrue(rendered.contains("\"timeToTun\": \"under_1s\""))
    }

    private fun gate(
        serviceState: TestServiceStateStore,
        screen: MutableRemoteAcceptanceScreenStateObserver,
        writer: RecordingRemoteDeviceAcceptanceEvidenceWriter,
        baselinePasses: Boolean = true,
        mutateWhen: () -> Boolean = { false },
        onTcpProbe: () -> Unit = {},
        screenOffDwellMs: Long = 0L,
        cancellationPersistenceTimeoutMs: Long = RemoteAcceptanceCancellationPersistenceTimeoutMs,
        recoveryReceiptSource: RemoteDeviceRecoveryReceiptSource = EmptyRemoteDeviceRecoveryReceiptSource,
    ): DefaultRemoteDeviceAcceptanceGate =
        DefaultRemoteDeviceAcceptanceGate(
            serviceStateStore = serviceState,
            screenStateObserver = screen,
            baselineProbe = baselineProbe(serviceState, baselinePasses, mutateWhen, onTcpProbe),
            networkFingerprintProvider =
                object : NetworkFingerprintProvider {
                    override fun capture() = null
                },
            evidenceWriter = writer,
            screenOffDwellMs = screenOffDwellMs,
            telemetryFreshTimeoutMs = 10L,
            cancellationPersistenceTimeoutMs = cancellationPersistenceTimeoutMs,
            recoveryReceiptSource = recoveryReceiptSource,
        )

    private fun baselineProbe(
        serviceState: TestServiceStateStore,
        baselinePasses: Boolean,
        mutateWhen: () -> Boolean,
        onTcpProbe: () -> Unit,
    ): RemoteDeviceAcceptanceBaselineProbe {
        var mutated = false
        return RemoteDeviceAcceptanceBaselineProbe(
            serviceStateStore = serviceState,
            relayCapabilityProbe =
                RelayCapabilityProbe(
                    tcpProbe =
                        RelayTcpProbe { _, _ ->
                            if (!mutated && mutateWhen()) {
                                mutated = true
                                onTcpProbe()
                            }
                            if (baselinePasses) {
                                RelayTcpProbeResult(succeeded = true, statusCode = 204)
                            } else {
                                RelayTcpProbeResult(succeeded = false, failure = RelayProbeFailure.TcpConnect)
                            }
                        },
                    udpProbe = RelayUdpAssociateProbe { _, _ -> RelayUdpProbeResult.success() },
                    payloadHealthProbe =
                        RelayUdpPayloadHealthProbe { _, families, _ ->
                            successfulPayloadHealth(families)
                        },
                ),
            underlayObservationProvider = FixedRemoteAcceptanceUnderlayProvider,
            deviceProvider = { Device },
            monotonicClock = { 1_000L },
            probeTargets = FixtureRemoteAcceptanceProbeTargets,
        )
    }

    private fun runningServiceState(
        updatedAt: Long,
        serviceStartedAt: Long = 10L,
    ): TestServiceStateStore =
        TestServiceStateStore(AppStatus.Running to Mode.VPN).apply {
            updateTelemetry(runningRealitySnapshot(updatedAt = updatedAt, serviceStartedAt = serviceStartedAt))
        }

    private fun runningRealitySnapshot(
        updatedAt: Long,
        serviceStartedAt: Long = 10L,
        restartCount: Int = 0,
        tunnelTxBytes: Long = 0L,
    ): ServiceTelemetrySnapshot =
        ServiceTelemetrySnapshot(
            status = AppStatus.Running,
            mode = Mode.VPN,
            tunnelStats = TunnelStats(txBytes = tunnelTxBytes),
            relayTelemetry =
                NativeRuntimeSnapshot(
                    source = "relay",
                    state = "running",
                    health = "healthy",
                    listenerAddress = "127.0.0.1:1080",
                    protocolKind = RelayKindVlessReality,
                ),
            serviceStartedAt = serviceStartedAt,
            restartCount = restartCount,
            updatedAt = updatedAt,
        )

    private companion object {
        val Device = RemoteDeviceAcceptanceDevice("SM-S928B", "unavailable", 35, "arm64-v8a")
        val FixtureRemoteAcceptanceProbeTargets =
            RemoteAcceptanceProbeTargets(
                catalogVersion = "fixture-v1",
                connectivityUrl = "https://acceptance.invalid/connectivity",
                ipv4Url = "https://acceptance-ipv4.invalid/generate_204",
                ipv6Url = "https://acceptance-ipv6.invalid/generate_204",
                udpAssociateTarget = InetSocketAddress("203.0.113.53", 53),
                udpPayloadTargets =
                    mapOf(
                        RelayUdpPayloadFamily.Ipv4 to InetSocketAddress("203.0.113.53", 53),
                        RelayUdpPayloadFamily.Ipv6 to InetSocketAddress(InetAddress.getByName("2001:db8::53"), 53),
                    ),
            )
    }
}

private class MutableRemoteAcceptanceScreenStateObserver(
    interactive: Boolean,
) : ScreenStateObserver {
    private val interactiveState = MutableStateFlow(interactive)

    override val isInteractive: StateFlow<Boolean> = interactiveState.asStateFlow()

    fun setInteractive(interactive: Boolean) {
        interactiveState.value = interactive
    }
}

private object FixedRemoteAcceptanceUnderlayProvider : AuthoritativeVpnUnderlayObservationProvider {
    override val changes: StateFlow<Long> = MutableStateFlow(0L)

    override fun capture(): NetworkPathObservation =
        NetworkPathObservation(
            generation = 1L,
            addressFamilies = listOf("ipv4"),
            defaultRouteFamilies = listOf("ipv4"),
            dnsServerFamilies = listOf("ipv4"),
        )
}

private fun successfulPayloadHealth(families: Set<RelayUdpPayloadFamily>): RelayUdpPayloadHealthEvidence =
    RelayUdpPayloadHealthEvidence(
        overallVerdict = RelayUdpPayloadHealthVerdict.Acknowledged.wireValue,
        families =
            families.map { family ->
                RelayUdpPayloadFamilyHealthEvidence(
                    family = family.wireValue,
                    controlBefore = RelayUdpPayloadControlOutcome.Acknowledged.wireValue,
                    controlAfter = RelayUdpPayloadControlOutcome.Acknowledged.wireValue,
                    maxAcknowledgedPayloadBytes = 1_232,
                    firstRepeatedFailedPayloadBytes = null,
                    attemptCount = 7,
                    verdict = RelayUdpPayloadHealthVerdict.Acknowledged.wireValue,
                )
            },
    )

private class RecordingRemoteDeviceAcceptanceEvidenceWriter(
    private val cancelAfterBegin: Boolean = false,
    private val cancellationStarted: CompletableDeferred<Unit>? = null,
    private val releaseCancellation: CompletableDeferred<Unit>? = null,
) : RemoteDeviceAcceptanceEvidenceWriter {
    val begunRuns = mutableListOf<String>()
    val events = mutableListOf<DeviceRuntimeEvidence.BackgroundSurvival>()
    val cancelledRuns = mutableListOf<String>()

    override suspend fun beginRun(
        runGeneration: String,
        observedAtMillis: Long,
    ) {
        begunRuns += runGeneration
        if (cancelAfterBegin) {
            throw CancellationException("cancel after pending marker")
        }
    }

    override suspend fun record(
        runGeneration: String,
        event: DeviceRuntimeEvidence.BackgroundSurvival,
    ) {
        events += event
    }

    override suspend fun cancelRun(
        runGeneration: String,
        observedAtMillis: Long,
    ) {
        cancellationStarted?.complete(Unit)
        releaseCancellation?.await()
        cancelledRuns += runGeneration
    }
}
