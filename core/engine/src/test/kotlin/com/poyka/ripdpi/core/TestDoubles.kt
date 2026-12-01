package com.poyka.ripdpi.core

import com.poyka.ripdpi.core.testing.FaultOutcome
import com.poyka.ripdpi.core.testing.FaultQueue
import com.poyka.ripdpi.core.testing.FaultSpec
import com.poyka.ripdpi.core.testing.faultThrowable
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeRipDpiSshHostKeyBindings : RipDpiSshHostKeyBindings {
    var resultCode: Int = 6
    var fingerprintSha256: String? = null
    var algorithm: String? = null

    override fun probeHostKey(
        addressLiteral: String,
        port: Int,
        timeoutMillis: Int,
        socketController: SshProbeSocketController,
        observationOut: Array<String?>,
    ): Int {
        observationOut[0] = fingerprintSha256
        observationOut[1] = algorithm
        return resultCode
    }
}

class FakeRipDpiProxyFactory(
    private val proxy: RipDpiProxyRuntime,
) : RipDpiProxyFactory {
    override fun create(): RipDpiProxyRuntime = proxy
}

class FakeRipDpiProxyRuntime : RipDpiProxyRuntime {
    var startResult: Int = 0
    var stopCount: Int = 0
    var startCount: Int = 0
    var lastPreferences: RipDpiProxyPreferences? = null
    var telemetryValue: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "proxy")

    override suspend fun startProxy(preferences: RipDpiProxyPreferences): Int {
        startCount += 1
        lastPreferences = preferences
        return startResult
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        // Fake runtime is ready as soon as startProxy is invoked.
    }

    override suspend fun stopProxy() {
        stopCount += 1
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot = telemetryValue

    override suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot) {
        // No-op in fake.
    }
}

enum class ProxyBindingFaultTarget {
    CREATE,
    START,
    STOP,
    TELEMETRY,
}

class FakeRipDpiProxyBindings :
    RipDpiProxyBindings,
    RipDpiProxyForwardingEvidenceBindings {
    companion object {
        private const val DEFAULT_START_BLOCK_TIMEOUT_MS = 60_000L
    }

    @Volatile var createdHandle: Long = 1L

    @Volatile var startResult: Int = 0

    @Volatile var createFailure: Throwable? = null

    @Volatile var createStartedSignal: CompletableDeferred<Unit>? = null

    @Volatile var createBlocker: CompletableDeferred<Unit>? = null

    @Volatile var startFailure: Throwable? = null

    @Volatile var stopFailure: Throwable? = null

    @Volatile var telemetryFailure: Throwable? = null

    @Volatile var forwardingEvidenceJson: String? = null

    @Volatile var updateFailure: Throwable? = null

    @Volatile var startedSignal: CompletableDeferred<Long>? = null

    @Volatile var startBlocker: CompletableDeferred<Unit>? = null

    @Volatile var telemetryStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var telemetryBlocker: CompletableDeferred<Unit>? = null

    @Volatile var updateStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var updateBlocker: CompletableDeferred<Unit>? = null

    @Volatile var destroySignal: CompletableDeferred<Long>? = null

    @Volatile var stopCompletesStartBlocker: Boolean = false

    /**
     * Invoked synchronously inside [stop], before the start blocker is
     * released. Lets a test drive an action (e.g. cancelling the stop caller)
     * at the exact point control is inside the native stop call.
     */
    @Volatile var onStop: ((Long) -> Unit)? = null

    @Volatile var startBlockTimeoutMillis: Long = DEFAULT_START_BLOCK_TIMEOUT_MS
    var lastCreatePayload: String? = null
    var lastStartedHandle: Long? = null
    var lastStoppedHandle: Long? = null
    var lastDestroyedHandle: Long? = null

    @Volatile var telemetryJson: String? = null
    val faults = FaultQueue<ProxyBindingFaultTarget>()
    val createdPayloads = mutableListOf<String>()
    val startedHandles = mutableListOf<Long>()
    val stoppedHandles = mutableListOf<Long>()
    val destroyedHandles = mutableListOf<Long>()
    val telemetryHandles = mutableListOf<Long>()
    val forwardingEvidenceHandles = mutableListOf<Long>()
    val updatedHandles = mutableListOf<Long>()

    override fun create(configJson: String): Long {
        faults.next(ProxyBindingFaultTarget.CREATE)?.throwOrIgnore()
        createFailure?.let { throw it }
        createStartedSignal?.complete(Unit)
        createBlocker?.awaitBlocking("FakeRipDpiProxyBindings.create")
        lastCreatePayload = configJson
        createdPayloads += configJson
        return createdHandle
    }

    override fun start(handle: Long): Int {
        lastStartedHandle = handle
        startedHandles += handle
        startedSignal?.complete(handle)
        startBlocker?.let { blocker ->
            try {
                runBlocking {
                    withTimeout(startBlockTimeoutMillis) {
                        blocker.await()
                    }
                }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError(
                    "FakeRipDpiProxyBindings.start blocked for more than ${startBlockTimeoutMillis}ms",
                    error,
                )
            }
        }
        faults.next(ProxyBindingFaultTarget.START)?.throwOrIgnore()
        startFailure?.let { throw it }
        return startResult
    }

    override fun stop(handle: Long) {
        lastStoppedHandle = handle
        stoppedHandles += handle
        onStop?.invoke(handle)
        if (stopCompletesStartBlocker) {
            startBlocker?.complete(Unit)
        }
        faults.next(ProxyBindingFaultTarget.STOP)?.throwOrIgnore()
        stopFailure?.let { throw it }
    }

    override fun pollTelemetry(handle: Long): String? {
        telemetryHandles += handle
        telemetryStartedSignal?.complete(handle)
        telemetryBlocker?.let { blocker ->
            try {
                runBlocking {
                    withTimeout(startBlockTimeoutMillis) {
                        blocker.await()
                    }
                }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError(
                    "FakeRipDpiProxyBindings.pollTelemetry blocked for more than ${startBlockTimeoutMillis}ms",
                    error,
                )
            }
        }
        faults.next(ProxyBindingFaultTarget.TELEMETRY)?.let { fault ->
            return fault.payloadResult() ?: telemetryJson
        }
        telemetryFailure?.let { throw it }
        return telemetryJson
    }

    override fun pollForwardingEvidence(handle: Long): String? {
        forwardingEvidenceHandles += handle
        return forwardingEvidenceJson
    }

    override fun destroy(handle: Long) {
        lastDestroyedHandle = handle
        destroyedHandles += handle
        destroySignal?.complete(handle)
    }

    override fun updateNetworkSnapshot(
        handle: Long,
        snapshotJson: String,
    ) {
        updatedHandles += handle
        updateStartedSignal?.complete(handle)
        updateBlocker?.let { blocker ->
            try {
                runBlocking {
                    withTimeout(startBlockTimeoutMillis) {
                        blocker.await()
                    }
                }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError(
                    "FakeRipDpiProxyBindings.updateNetworkSnapshot blocked for more than ${startBlockTimeoutMillis}ms",
                    error,
                )
            }
        }
        updateFailure?.let { throw it }
    }

    override fun geoIpMetadata(
        geoipDbPath: String,
        geositeDbPath: String,
        ip: String,
    ): RipDpiGeoIpMetadata? = null
}

class FakeTun2SocksBridge : Tun2SocksBridge {
    var startedConfig: Tun2SocksConfig? = null
    var startedTunFd: Int? = null
    var stopCount: Int = 0
    var statsValue: TunnelStats = TunnelStats()
    var statsFailure: Throwable? = null
    var telemetryValue: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "tunnel")
    var startedFlowAttributionBridge: Any? = null

    override suspend fun start(
        config: Tun2SocksConfig,
        tunFd: Int,
        flowAttributionBridge: Any?,
    ) {
        startedConfig = config
        startedTunFd = tunFd
        startedFlowAttributionBridge = flowAttributionBridge
    }

    override suspend fun stop() {
        stopCount += 1
    }

    override suspend fun stats(): TunnelStats {
        statsFailure?.let { throw it }
        return statsValue
    }

    override suspend fun telemetry(): NativeRuntimeSnapshot = telemetryValue
}

enum class TunnelBindingFaultTarget {
    CREATE,
    START,
    STOP,
    STATS,
    TELEMETRY,
}

class FakeTun2SocksBridgeFactory(
    private val bridge: Tun2SocksBridge = FakeTun2SocksBridge(),
) : Tun2SocksBridgeFactory {
    override fun create(): Tun2SocksBridge = bridge
}

class FakeTun2SocksBindings : Tun2SocksBindings {
    @Volatile var createdHandle: Long = 1L

    @Volatile var createFailure: Throwable? = null

    @Volatile var createStartedSignal: CompletableDeferred<Unit>? = null

    @Volatile var createBlocker: CompletableDeferred<Unit>? = null

    @Volatile var startFailure: Throwable? = null

    @Volatile var stopFailure: Throwable? = null

    @Volatile var statsFailure: Throwable? = null

    @Volatile var forwardingEvidenceFailure: Throwable? = null

    @Volatile var telemetryFailure: Throwable? = null

    @Volatile var statsStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var statsBlocker: CompletableDeferred<Unit>? = null

    @Volatile var telemetryStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var telemetryBlocker: CompletableDeferred<Unit>? = null

    @Volatile var destroySignal: CompletableDeferred<Long>? = null
    var lastCreatePayload: String? = null
    var lastStartHandle: Long? = null
    var lastStartTunFd: Int? = null
    var lastStopHandle: Long? = null
    var lastDestroyedHandle: Long? = null

    @Volatile var nativeStats: LongArray = longArrayOf()

    @Volatile var icmpIngressPackets: Long = 0

    @Volatile var telemetryJson: String? = null

    @Volatile var forwardingEvidenceJson: String? = null
    val faults = FaultQueue<TunnelBindingFaultTarget>()
    val createdPayloads = mutableListOf<String>()
    val startedHandles = mutableListOf<Long>()
    val stoppedHandles = mutableListOf<Long>()
    val destroyedHandles = mutableListOf<Long>()
    val statsHandles = mutableListOf<Long>()
    val forwardingEvidenceHandles = mutableListOf<Long>()
    val telemetryHandles = mutableListOf<Long>()

    override fun create(configJson: String): Long {
        faults.next(TunnelBindingFaultTarget.CREATE)?.throwOrIgnore()
        createFailure?.let { throw it }
        createStartedSignal?.complete(Unit)
        createBlocker?.awaitBlocking("FakeTun2SocksBindings.create")
        lastCreatePayload = configJson
        createdPayloads += configJson
        return createdHandle
    }

    override fun start(
        handle: Long,
        tunFd: Int,
    ) {
        lastStartHandle = handle
        lastStartTunFd = tunFd
        startedHandles += handle
        faults.next(TunnelBindingFaultTarget.START)?.throwOrIgnore()
        startFailure?.let { throw it }
    }

    override fun stop(handle: Long) {
        lastStopHandle = handle
        stoppedHandles += handle
        faults.next(TunnelBindingFaultTarget.STOP)?.throwOrIgnore()
        stopFailure?.let { throw it }
    }

    override fun getStats(handle: Long): LongArray {
        statsHandles += handle
        statsStartedSignal?.complete(handle)
        statsBlocker?.awaitBlocking("FakeTun2SocksBindings.getStats")
        faults.next(TunnelBindingFaultTarget.STATS)?.throwOrIgnore()
        statsFailure?.let { throw it }
        return nativeStats
    }

    override fun getForwardingEvidence(handle: Long): String? {
        forwardingEvidenceHandles += handle
        forwardingEvidenceFailure?.let { throw it }
        return forwardingEvidenceJson
    }

    override fun getIcmpIngressPackets(handle: Long): Long = icmpIngressPackets

    override fun getTelemetry(handle: Long): String? {
        telemetryHandles += handle
        telemetryStartedSignal?.complete(handle)
        telemetryBlocker?.awaitBlocking("FakeTun2SocksBindings.getTelemetry")
        faults.next(TunnelBindingFaultTarget.TELEMETRY)?.let { fault ->
            return fault.payloadResult() ?: telemetryJson
        }
        telemetryFailure?.let { throw it }
        return telemetryJson
    }

    override fun destroy(handle: Long) {
        lastDestroyedHandle = handle
        destroyedHandles += handle
        destroySignal?.complete(handle)
    }

    var lastFlowAttributionBridge: Any? = null
        private set

    var flowAttributionUnregisteredToken: Long? = null
        private set

    var flowAttributionTokenResult: Long = FLOW_ATTRIBUTION_TOKEN

    var flowAttributionUnregisterFailure: Throwable? = null

    var flowAttributionStartedSignal: CompletableDeferred<Unit>? = null

    var flowAttributionBlocker: CompletableDeferred<Unit>? = null

    override fun registerFlowAttribution(bridge: Any): Long {
        flowAttributionStartedSignal?.complete(Unit)
        flowAttributionBlocker?.awaitBlocking("FakeTun2SocksBindings.registerFlowAttribution")
        lastFlowAttributionBridge = bridge
        return flowAttributionTokenResult
    }

    override fun unregisterFlowAttribution(token: Long) {
        flowAttributionUnregisteredToken = token
        flowAttributionUnregisterFailure?.let { throw it }
    }

    private companion object {
        const val FLOW_ATTRIBUTION_TOKEN = 0xF10AL
    }
}

class FakeRipDpiRelayBindings : RipDpiRelayBindings {
    @Volatile var createdHandle: Long = 1L

    @Volatile var startResult: Int = 0

    @Volatile var createFailure: Throwable? = null

    @Volatile var startFailure: Throwable? = null

    @Volatile var stopFailure: Throwable? = null

    @Volatile var telemetryFailure: Throwable? = null

    @Volatile var startedSignal: CompletableDeferred<Long>? = null

    @Volatile var startBlocker: CompletableDeferred<Unit>? = null
    var lastCreatePayload: String? = null
    var lastStartedHandle: Long? = null
    var lastStoppedHandle: Long? = null
    var lastDestroyedHandle: Long? = null

    @Volatile var telemetryJson: String? = null

    override fun create(configJson: String): Long {
        createFailure?.let { throw it }
        lastCreatePayload = configJson
        return createdHandle
    }

    override fun start(handle: Long): Int {
        lastStartedHandle = handle
        startedSignal?.complete(handle)
        startBlocker?.awaitBlocking("FakeRipDpiRelayBindings.start")
        startFailure?.let { throw it }
        return startResult
    }

    override fun stop(handle: Long) {
        lastStoppedHandle = handle
        stopFailure?.let { throw it }
    }

    override fun pollTelemetry(handle: Long): String? {
        telemetryFailure?.let { throw it }
        return telemetryJson
    }

    override fun destroy(handle: Long) {
        lastDestroyedHandle = handle
    }
}

class FakeRipDpiWarpBindings : RipDpiWarpBindings {
    @Volatile var createdHandle: Long = 1L

    @Volatile var startResult: Int = 0

    @Volatile var createFailure: Throwable? = null

    @Volatile var startFailure: Throwable? = null

    @Volatile var stopFailure: Throwable? = null

    @Volatile var telemetryFailure: Throwable? = null

    @Volatile var startedSignal: CompletableDeferred<Long>? = null

    @Volatile var startBlocker: CompletableDeferred<Unit>? = null

    @Volatile var telemetryStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var telemetryBlocker: CompletableDeferred<Unit>? = null

    @Volatile var destroySignal: CompletableDeferred<Long>? = null

    @Volatile var stopCompletesStartBlocker: Boolean = false
    var lastCreatePayload: String? = null
    var lastStartedHandle: Long? = null
    var lastStoppedHandle: Long? = null
    var lastDestroyedHandle: Long? = null

    @Volatile var telemetryJson: String? = null

    override fun create(configJson: String): Long {
        createFailure?.let { throw it }
        lastCreatePayload = configJson
        return createdHandle
    }

    override fun start(handle: Long): Int {
        lastStartedHandle = handle
        startedSignal?.complete(handle)
        startBlocker?.awaitBlocking("FakeRipDpiWarpBindings.start")
        startFailure?.let { throw it }
        return startResult
    }

    override fun stop(handle: Long) {
        lastStoppedHandle = handle
        if (stopCompletesStartBlocker) {
            startBlocker?.complete(Unit)
        }
        stopFailure?.let { throw it }
    }

    override fun pollTelemetry(handle: Long): String? {
        telemetryStartedSignal?.complete(handle)
        telemetryBlocker?.awaitBlocking("FakeRipDpiWarpBindings.pollTelemetry")
        telemetryFailure?.let { throw it }
        return telemetryJson
    }

    override fun destroy(handle: Long) {
        lastDestroyedHandle = handle
        destroySignal?.complete(handle)
    }
}

enum class DiagnosticsBindingFaultTarget {
    CREATE,
    START_SCAN,
    CANCEL,
    POLL_PROGRESS,
    TAKE_REPORT,
    PASSIVE_EVENTS,
    DESTROY,
}

class FakeNetworkDiagnosticsBindings : NetworkDiagnosticsBindings {
    enum class ScanState {
        READY,
        SCANNING,
    }

    var createdHandle: Long = 1L
    var createFailure: Throwable? = null
    var startFailure: Throwable? = null
    var pollProgressFailure: Throwable? = null
    var takeReportFailure: Throwable? = null
    var passiveEventsFailure: Throwable? = null
    var progressJson: String? = null
    var reportJson: String? = null
    var passiveEventsJson: String? = "[]"
    var state: ScanState = ScanState.READY
    var createCount: Int = 0

    @Volatile var progressStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var progressBlocker: CompletableDeferred<Unit>? = null

    @Volatile var reportStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var reportBlocker: CompletableDeferred<Unit>? = null

    @Volatile var passiveEventsStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var passiveEventsBlocker: CompletableDeferred<Unit>? = null

    @Volatile var cancelStartedSignal: CompletableDeferred<Long>? = null

    @Volatile var destroyStartedSignal: CompletableDeferred<Long>? = null
    val faults = FaultQueue<DiagnosticsBindingFaultTarget>()
    var lastStartedHandle: Long? = null
    var lastStartedRequestJson: String? = null
    var lastStartedSessionId: String? = null
    val cancelledHandles = mutableListOf<Long>()
    val destroyedHandles = mutableListOf<Long>()
    val progressHandles = mutableListOf<Long>()
    val reportHandles = mutableListOf<Long>()
    val passiveEventHandles = mutableListOf<Long>()

    override fun create(): Long {
        faults.next(DiagnosticsBindingFaultTarget.CREATE)?.throwOrIgnore()
        createFailure?.let { throw it }
        createCount += 1
        return createdHandle
    }

    override fun startScan(
        handle: Long,
        requestJson: String,
        sessionId: String,
    ) {
        if (state == ScanState.SCANNING) {
            error("diagnostics scan already running")
        }
        lastStartedHandle = handle
        lastStartedRequestJson = requestJson
        lastStartedSessionId = sessionId
        faults.next(DiagnosticsBindingFaultTarget.START_SCAN)?.throwOrIgnore()
        startFailure?.let { throw it }
        state = ScanState.SCANNING
    }

    override fun cancelScan(handle: Long) {
        cancelledHandles += handle
        cancelStartedSignal?.complete(handle)
        faults.next(DiagnosticsBindingFaultTarget.CANCEL)?.throwOrIgnore()
        state = ScanState.READY
    }

    override fun pollProgress(handle: Long): String? {
        progressHandles += handle
        progressStartedSignal?.complete(handle)
        progressBlocker?.awaitBlocking("FakeNetworkDiagnosticsBindings.pollProgress")
        faults.next(DiagnosticsBindingFaultTarget.POLL_PROGRESS)?.let { fault ->
            return fault.payloadResult() ?: progressJson
        }
        pollProgressFailure?.let { throw it }
        return progressJson
    }

    override fun takeReport(handle: Long): String? {
        reportHandles += handle
        reportStartedSignal?.complete(handle)
        reportBlocker?.awaitBlocking("FakeNetworkDiagnosticsBindings.takeReport")
        faults.next(DiagnosticsBindingFaultTarget.TAKE_REPORT)?.let { fault ->
            return fault.payloadResult().also { consumeReport() }
        }
        takeReportFailure?.let { throw it }
        return consumeReport()
    }

    private fun consumeReport(): String? = synchronized(this) { reportJson.also { reportJson = null } }

    override fun pollPassiveEvents(handle: Long): String? {
        passiveEventHandles += handle
        passiveEventsStartedSignal?.complete(handle)
        passiveEventsBlocker?.awaitBlocking("FakeNetworkDiagnosticsBindings.pollPassiveEvents")
        faults.next(DiagnosticsBindingFaultTarget.PASSIVE_EVENTS)?.let { fault ->
            return fault.payloadResult() ?: passiveEventsJson
        }
        passiveEventsFailure?.let { throw it }
        return passiveEventsJson
    }

    override fun destroy(handle: Long) {
        destroyedHandles += handle
        destroyStartedSignal?.complete(handle)
        faults.next(DiagnosticsBindingFaultTarget.DESTROY)?.throwOrIgnore()
        state = ScanState.READY
    }
}

private fun <T> FaultSpec<T>.throwOrIgnore() {
    when (outcome) {
        FaultOutcome.MALFORMED_PAYLOAD,
        FaultOutcome.BLANK_PAYLOAD,
        -> Unit

        else -> throw faultThrowable(outcome, message)
    }
}

private fun <T> FaultSpec<T>.payloadResult(): String? =
    when (outcome) {
        FaultOutcome.MALFORMED_PAYLOAD -> {
            payload ?: """{"malformed"""
        }

        FaultOutcome.BLANK_PAYLOAD -> {
            payload ?: ""
        }

        else -> {
            throw faultThrowable(outcome, message)
        }
    }

private fun CompletableDeferred<Unit>.awaitBlocking(label: String) {
    try {
        runBlocking {
            withTimeout(60_000L) {
                await()
            }
        }
    } catch (error: TimeoutCancellationException) {
        throw AssertionError("$label blocked for more than 60000ms", error)
    }
}

class FakeRipDpiProxyBindingsTest {
    @Test
    fun blockedStartFailsFastInsteadOfHanging() {
        val bindings =
            FakeRipDpiProxyBindings().apply {
                startBlocker = CompletableDeferred()
                startBlockTimeoutMillis = 1L
            }

        val error =
            runCatching {
                bindings.start(handle = 1L)
            }.exceptionOrNull()

        assertTrue(error is AssertionError)
    }
}
