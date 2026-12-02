package com.poyka.ripdpi.data

import android.util.Log
import com.poyka.ripdpi.data.runtime.ApplicationScope
import com.poyka.ripdpi.data.runtime.NoopWidgetNotifier
import com.poyka.ripdpi.data.runtime.WidgetNotifier
import com.poyka.ripdpi.data.runtime.WidgetSnapshot
import com.poyka.ripdpi.data.runtime.WidgetStateRepository
import com.poyka.ripdpi.data.runtime.WidgetUpdateTarget
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeFieldTelemetry
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.status.deriveRuntimeFieldTelemetry
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

internal const val WidgetTelemetryUpdateIntervalMillis = 30_000L

sealed class ServiceEvent {
    data class Failed(
        val sender: Sender,
        val reason: FailureReason,
        /** Coarse runtime state captured synchronously when the failure was published. */
        val statusAtFailure: AppStatus? = null,
        val modeAtFailure: Mode? = null,
    ) : ServiceEvent()

    data class PermissionRevoked(
        val kind: String,
    ) : ServiceEvent()
}

sealed class ServiceHistoryEvent {
    data class StatusChanged(
        val status: AppStatus,
        val mode: Mode,
    ) : ServiceHistoryEvent()

    data class Failed(
        val event: ServiceEvent.Failed,
    ) : ServiceHistoryEvent()
}

/**
 * Service-state contract for the singleton runtime-history consumer.
 *
 * [historyEvents] is a lossless, single-consumer queue: collecting it from a second owner would split
 * transitions instead of broadcasting them. Status/failure publishers are deliberately low-rate.
 */
interface OrderedServiceStateStore : ServiceStateStore {
    val historyEvents: Flow<ServiceHistoryEvent>
}

object NetworkHandoverStates {
    const val Observed = "observed"
    const val WaitingForNetwork = "waiting_for_network"
    const val DeferredCaptivePortal = "deferred_captive_portal"
    const val Restarting = "restarting"
    const val RetryScheduled = "retry_scheduled"
    const val RuntimeReady = "runtime_ready"
    const val Revalidated = "revalidated"
    const val Failed = "failed"

    private val inProgress = setOf(Observed, WaitingForNetwork, DeferredCaptivePortal, Restarting, RetryScheduled)

    fun isInProgress(state: String?): Boolean = state in inProgress

    fun isRuntimeReady(state: String?): Boolean = state == RuntimeReady || state == Revalidated
}

data class ServiceTelemetrySnapshot(
    val mode: Mode? = null,
    val status: AppStatus = AppStatus.Halted,
    val tunnelStats: TunnelStats = TunnelStats(),
    val proxyTelemetry: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "proxy"),
    val proxyTelemetryStatus: RuntimeTelemetryStatus = RuntimeTelemetryStatus.NoData,
    val relayTelemetry: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "relay"),
    val relayTelemetryStatus: RuntimeTelemetryStatus = RuntimeTelemetryStatus.NoData,
    val warpTelemetry: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "warp"),
    val warpTelemetryStatus: RuntimeTelemetryStatus = RuntimeTelemetryStatus.NoData,
    /**
     * AmneziaWG egress telemetry, populated when AWG is the active VPN-mode egress.
     * Idle (health = "idle") when the session runs a relay egress instead.
     * Mirrors [warpTelemetry] structurally; the two WireGuard transports are mutually exclusive.
     */
    val awgTelemetry: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "awg"),
    val awgTelemetryStatus: RuntimeTelemetryStatus = RuntimeTelemetryStatus.NoData,
    val tunnelTelemetry: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "tunnel"),
    val tunnelTelemetryStatus: RuntimeTelemetryStatus = RuntimeTelemetryStatus.NoData,
    val networkHandoverState: String? = null,
    val runtimeFieldTelemetry: RuntimeFieldTelemetry = RuntimeFieldTelemetry(),
    val initialTransportRaceSnapshot: InitialTransportRaceSnapshot? = null,
    /**
     * Live Xray provider engine snapshot, populated only when the active session
     * runs the Xray provider. Additive runtime DTO field (no proto/schema bump):
     * the typed provider health axis surfaced DISTINCTLY from the tunnel
     * data-plane telemetry above. Every field on it is already privacy-safe —
     * versions, states, error classes, and an ALREADY-REDACTED failure detail
     * (see [com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot]). Null for the
     * native provider path.
     */
    val xrayProviderSnapshot: com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot? = null,
    val serviceStartedAt: Long? = null,
    val restartCount: Int = 0,
    val lastFailureSender: Sender? = null,
    val lastFailureAt: Long? = null,
    /**
     * Sticky "the foreign upstream relay died after connecting" signal. When true, the
     * base proxy/VPN runtime is intentionally kept alive but traffic egresses DIRECT,
     * so the Home actuator surfaces a Degraded (not Locked) status. Set by the relay
     * exit handlers on an unexpected relay exit; cleared on the next relay start and on
     * service stop. Driven only by an explicit relay-failure event — never inferred from
     * the absence of live relay sessions (subprocess relays never populate those).
     */
    val relayFailed: Boolean = false,
    val updatedAt: Long = 0L,
)

@Serializable
data class InitialTransportRaceCandidateSnapshot(
    val transportClass: String,
    val outcome: String,
    val latencyMs: Long? = null,
)

@Serializable
data class InitialTransportRaceSnapshot(
    val state: String,
    val candidates: List<InitialTransportRaceCandidateSnapshot> = emptyList(),
    val selectedTransportClass: String? = null,
    val usedCachedFallback: Boolean = false,
)

interface ServiceStateStore {
    /**
     * The canonical runtime-state observable — the current [AppStatus] paired
     * with the active [Mode]. RIPDPI has no single unified `RuntimeMode` type;
     * runtime state is this pair plus the relay / root / diagnostics layers
     * inferred from settings and native handles. See
     * `docs/architecture/RUNTIME_MODES.md`, "The runtime mode state model".
     */
    val status: StateFlow<Pair<AppStatus, Mode>>
    val events: SharedFlow<ServiceEvent>

    val telemetry: StateFlow<ServiceTelemetrySnapshot>

    fun setStatus(
        status: AppStatus,
        mode: Mode,
    )

    fun emitFailed(
        sender: Sender,
        reason: FailureReason,
    )

    fun updateTelemetry(snapshot: ServiceTelemetrySnapshot)

    /**
     * Opens a writer for one service-session generation.
     *
     * The default keeps lightweight test doubles source-compatible. The production store returns a
     * generation-bound facade so callbacks retained by a stopped service cannot mutate a newer session.
     */
    fun beginSession(mode: Mode): ServiceStateStore {
        setStatus(AppStatus.Halted, mode)
        updateTelemetry(ServiceTelemetrySnapshot(mode = mode, status = AppStatus.Halted))
        return this
    }

    /** Revokes this writer and optionally publishes its terminal failure atomically. */
    fun endSession(
        sender: Sender? = null,
        reason: FailureReason? = null,
    ) {
        require((sender == null) == (reason == null)) { "Terminal failure requires both sender and reason" }
        if (sender != null && reason != null) emitFailed(sender, reason)
    }
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@Singleton
class DefaultServiceStateStore
    @Inject
    constructor(
        private val widgetStateRepository: WidgetStateRepository,
        private val widgetNotifier: WidgetNotifier,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
    ) : OrderedServiceStateStore {
        constructor() : this(
            NoopWidgetStateRepository,
            NoopWidgetNotifier,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        private val lock = Any()

        private val projection =
            MutableStateFlow(
                ServiceStateProjection(
                    status = AppStatus.Halted to Mode.VPN,
                    telemetry = ServiceTelemetrySnapshot(),
                ),
            )
        override val status: StateFlow<Pair<AppStatus, Mode>> =
            MappedStateFlow(projection, ServiceStateProjection::status)

        private val eventStream = MutableStateFlow(SessionEventStream(generation = 0L))
        override val events: SharedFlow<ServiceEvent> =
            eventStream
                .flatMapLatest { stream ->
                    stream.events
                        .receiveAsFlow()
                        .filter { stream === eventStream.value }
                }.buffer(capacity = 0)
                .shareIn(
                    scope = applicationScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0L),
                    replay = 0,
                )
        private val historyEventStream = Channel<ServiceHistoryEvent>(capacity = Channel.UNLIMITED)

        /** Status and failure transitions serialized under the state-store lock. */
        override val historyEvents: Flow<ServiceHistoryEvent> = historyEventStream.receiveAsFlow()

        override val telemetry: StateFlow<ServiceTelemetrySnapshot> =
            MappedStateFlow(projection, ServiceStateProjection::telemetry)

        init {
            publishHistoryStatus(AppStatus.Halted, Mode.VPN)
            applicationScope.launch {
                val snapshots = projection.map { state -> toWidgetSnapshot(state.status, state.telemetry) }
                merge(
                    snapshots
                        .distinctUntilChangedBy(WidgetSnapshot::controlState)
                        .map { WidgetPublication(it, WidgetUpdateTarget.All) },
                    snapshots
                        .sample(WidgetTelemetryUpdateIntervalMillis)
                        .map { WidgetPublication(it, WidgetUpdateTarget.Telemetry) },
                ).distinctUntilChangedBy(WidgetPublication::snapshot)
                    .collect { publication ->
                        // Widgets are best effort: a DataStore or Glance failure (ENOSPC, corrupt file)
                        // must not end the collector or reach the process crash handler.
                        runCatching {
                            widgetStateRepository.write(publication.snapshot)
                            widgetNotifier.pushUpdate(publication.target)
                        }.onFailure { error ->
                            if (error is CancellationException || error !is Exception) throw error
                            // Class name only: exception messages can carry file paths.
                            // A later, different snapshot is published again.
                            Log.w(WidgetLogTag, "Widget publication failed: ${error.javaClass.name}")
                        }
                    }
            }
        }

        override fun setStatus(
            status: AppStatus,
            mode: Mode,
        ) {
            synchronized(lock) {
                val currentProjection = projection.value
                val previousStatus = currentProjection.status.first
                val startsSession =
                    status == AppStatus.Running && previousStatus != AppStatus.Running &&
                        previousStatus != AppStatus.Blocked
                val previousStatusPair = currentProjection.status
                val now = System.currentTimeMillis()
                val currentTelemetry = currentProjection.telemetry
                projection.value =
                    ServiceStateProjection(
                        status = status to mode,
                        telemetry =
                            currentTelemetry.copy(
                                mode = mode,
                                status = status,
                                serviceStartedAt =
                                    when {
                                        startsSession -> {
                                            now
                                        }

                                        status == AppStatus.Running || status == AppStatus.Blocked -> {
                                            currentTelemetry.serviceStartedAt
                                        }

                                        else -> {
                                            null
                                        }
                                    },
                                restartCount =
                                    when {
                                        startsSession -> {
                                            currentTelemetry.restartCount +
                                                1
                                        }

                                        else -> {
                                            currentTelemetry.restartCount
                                        }
                                    },
                                updatedAt = now,
                            ),
                    )
                if (previousStatusPair != status to mode) {
                    publishHistoryStatus(status, mode)
                }
            }
        }

        override fun emitFailed(
            sender: Sender,
            reason: FailureReason,
        ) {
            synchronized(lock) {
                publishFailedEvent(eventStream.value, sender, reason)
            }
        }

        override fun updateTelemetry(snapshot: ServiceTelemetrySnapshot) {
            synchronized(lock) {
                val currentProjection = projection.value
                val currentTelemetry = currentProjection.telemetry
                projection.value =
                    currentProjection.copy(
                        telemetry =
                            snapshot.copy(
                                serviceStartedAt = snapshot.serviceStartedAt ?: currentTelemetry.serviceStartedAt,
                                restartCount = maxOf(snapshot.restartCount, currentTelemetry.restartCount),
                                lastFailureSender = snapshot.lastFailureSender ?: currentTelemetry.lastFailureSender,
                                lastFailureAt = snapshot.lastFailureAt ?: currentTelemetry.lastFailureAt,
                            ),
                    )
            }
        }

        override fun beginSession(mode: Mode): ServiceStateStore {
            val generation =
                synchronized(lock) {
                    val previousEventStream = eventStream.value
                    val previousStatus = projection.value.status
                    val generation = previousEventStream.generation + 1L
                    val restartCount = projection.value.telemetry.restartCount
                    eventStream.value = SessionEventStream(generation)
                    previousEventStream.events.close()
                    projection.value =
                        ServiceStateProjection(
                            status = AppStatus.Halted to mode,
                            telemetry =
                                ServiceTelemetrySnapshot(
                                    mode = mode,
                                    status = AppStatus.Halted,
                                    restartCount = restartCount,
                                ),
                        )
                    if (previousStatus != AppStatus.Halted to mode) {
                        publishHistoryStatus(AppStatus.Halted, mode)
                    }
                    generation
                }
            return SessionBoundServiceStateStore(this, generation)
        }

        private fun setStatusForSession(
            generation: Long,
            status: AppStatus,
            mode: Mode,
        ) {
            synchronized(lock) {
                if (generation != eventStream.value.generation) return
                setStatus(status, mode)
            }
        }

        private fun emitFailedForSession(
            generation: Long,
            sender: Sender,
            reason: FailureReason,
        ) {
            synchronized(lock) {
                val stream = eventStream.value
                if (generation != stream.generation) return
                publishFailedEvent(stream, sender, reason)
            }
        }

        private fun updateTelemetryForSession(
            generation: Long,
            snapshot: ServiceTelemetrySnapshot,
        ) {
            synchronized(lock) {
                if (generation != eventStream.value.generation) return
                updateTelemetry(snapshot)
            }
        }

        private fun endSessionForSession(
            generation: Long,
            sender: Sender?,
            reason: FailureReason?,
        ) {
            synchronized(lock) {
                require((sender == null) == (reason == null)) { "Terminal failure requires both sender and reason" }
                val currentStream = eventStream.value
                if (generation != currentStream.generation) return
                val terminalStream = SessionEventStream(generation + 1L)
                eventStream.value = terminalStream
                currentStream.events.close()
                if (sender != null && reason != null) {
                    publishFailedEvent(terminalStream, sender, reason)
                }
                val terminalProjection = projection.value
                val previousStatus = terminalProjection.status
                val mode = terminalProjection.status.second
                val terminalTelemetry = terminalProjection.telemetry
                val resetTelemetry =
                    ServiceTelemetrySnapshot(
                        mode = mode,
                        status = AppStatus.Halted,
                        restartCount = terminalTelemetry.restartCount,
                        lastFailureSender = terminalTelemetry.lastFailureSender,
                        lastFailureAt = terminalTelemetry.lastFailureAt,
                        updatedAt = System.currentTimeMillis(),
                    )
                projection.value =
                    ServiceStateProjection(
                        status = AppStatus.Halted to mode,
                        telemetry =
                            resetTelemetry.copy(
                                runtimeFieldTelemetry =
                                    if (reason != null) {
                                        deriveRuntimeFieldTelemetry(
                                            telemetryNetworkFingerprintHash = null,
                                            winningTcpStrategyFamily = null,
                                            winningQuicStrategyFamily = null,
                                            winningDnsStrategyFamily = null,
                                            proxyTelemetry = resetTelemetry.proxyTelemetry,
                                            relayTelemetry = resetTelemetry.relayTelemetry,
                                            warpTelemetry = resetTelemetry.warpTelemetry,
                                            tunnelTelemetry = resetTelemetry.tunnelTelemetry,
                                            tunnelRecoveryRetryCount = 0,
                                            failureReason = reason,
                                            failureAtMillis = resetTelemetry.lastFailureAt,
                                        )
                                    } else {
                                        RuntimeFieldTelemetry(
                                            failureClass = terminalTelemetry.runtimeFieldTelemetry.failureClass,
                                        )
                                    },
                            ),
                    )
                if (previousStatus != AppStatus.Halted to mode) {
                    publishHistoryStatus(AppStatus.Halted, mode)
                }
            }
        }

        private fun publishHistoryStatus(
            status: AppStatus,
            mode: Mode,
        ) {
            check(historyEventStream.trySend(ServiceHistoryEvent.StatusChanged(status, mode)).isSuccess) {
                "Service history event stream is unavailable"
            }
        }

        private fun publishFailedEvent(
            stream: SessionEventStream,
            sender: Sender,
            reason: FailureReason,
        ) {
            val now = System.currentTimeMillis()
            val currentProjection = projection.value
            val (statusAtFailure, modeAtFailure) = currentProjection.status
            val currentTelemetry = currentProjection.telemetry
            projection.value =
                currentProjection.copy(
                    telemetry =
                        currentTelemetry.copy(
                            runtimeFieldTelemetry =
                                deriveRuntimeFieldTelemetry(
                                    telemetryNetworkFingerprintHash =
                                        currentTelemetry.runtimeFieldTelemetry.telemetryNetworkFingerprintHash,
                                    winningTcpStrategyFamily =
                                        currentTelemetry.runtimeFieldTelemetry.winningTcpStrategyFamily,
                                    winningQuicStrategyFamily =
                                        currentTelemetry.runtimeFieldTelemetry.winningQuicStrategyFamily,
                                    winningDnsStrategyFamily =
                                        currentTelemetry.runtimeFieldTelemetry.winningDnsStrategyFamily,
                                    proxyTelemetry = currentTelemetry.proxyTelemetry,
                                    relayTelemetry = currentTelemetry.relayTelemetry,
                                    warpTelemetry = currentTelemetry.warpTelemetry,
                                    tunnelTelemetry = currentTelemetry.tunnelTelemetry,
                                    tunnelRecoveryRetryCount =
                                        currentTelemetry.runtimeFieldTelemetry.tunnelRecoveryRetryCount,
                                    failureReason = reason,
                                    failureAtMillis = now,
                                ),
                            lastFailureSender = sender,
                            lastFailureAt = now,
                            updatedAt = now,
                        ),
                )
            val event =
                ServiceEvent.Failed(
                    sender = sender,
                    reason = reason,
                    statusAtFailure = statusAtFailure,
                    modeAtFailure = modeAtFailure,
                )
            check(stream.events.trySend(event).isSuccess) {
                "Service event stream is unavailable"
            }
            check(historyEventStream.trySend(ServiceHistoryEvent.Failed(event)).isSuccess) {
                "Service history event stream is unavailable"
            }
        }

        private class SessionBoundServiceStateStore(
            private val delegate: DefaultServiceStateStore,
            private val generation: Long,
        ) : ServiceStateStore {
            override val status: StateFlow<Pair<AppStatus, Mode>> = delegate.status
            override val events: SharedFlow<ServiceEvent> = delegate.events
            override val telemetry: StateFlow<ServiceTelemetrySnapshot> = delegate.telemetry

            override fun setStatus(
                status: AppStatus,
                mode: Mode,
            ) = delegate.setStatusForSession(generation, status, mode)

            override fun emitFailed(
                sender: Sender,
                reason: FailureReason,
            ) = delegate.emitFailedForSession(generation, sender, reason)

            override fun updateTelemetry(snapshot: ServiceTelemetrySnapshot) =
                delegate.updateTelemetryForSession(generation, snapshot)

            override fun beginSession(mode: Mode): ServiceStateStore =
                error("A session-bound state writer cannot open another session")

            override fun endSession(
                sender: Sender?,
                reason: FailureReason?,
            ) = delegate.endSessionForSession(generation, sender, reason)
        }
    }

private data class ServiceStateProjection(
    val status: Pair<AppStatus, Mode>,
    val telemetry: ServiceTelemetrySnapshot,
)

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class MappedStateFlow<T, R>(
    private val upstream: StateFlow<T>,
    private val transform: (T) -> R,
) : StateFlow<R> {
    override val value: R
        get() = transform(upstream.value)

    override val replayCache: List<R>
        get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        var initialized = false
        var previous: R? = null
        upstream.collect { upstreamValue ->
            val mapped = transform(upstreamValue)
            if (!initialized || mapped != previous) {
                initialized = true
                previous = mapped
                collector.emit(mapped)
            }
        }
    }
}

private data class SessionEventStream(
    val generation: Long,
    val events: Channel<ServiceEvent> = Channel(capacity = Channel.UNLIMITED),
)

private data class WidgetPublication(
    val snapshot: WidgetSnapshot,
    val target: WidgetUpdateTarget,
)

private data class WidgetControlState(
    val status: AppStatus,
    val mode: Mode?,
    val restartCount: Int,
)

private fun WidgetSnapshot.controlState(): WidgetControlState =
    WidgetControlState(
        status = status,
        mode = mode,
        restartCount = restartCount,
    )

private fun toWidgetSnapshot(
    statusPair: Pair<AppStatus, Mode>,
    telemetry: ServiceTelemetrySnapshot,
): WidgetSnapshot {
    val startedAt = telemetry.serviceStartedAt
    val uptimeMs =
        if (statusPair.first == AppStatus.Running && startedAt != null) {
            System.currentTimeMillis() - startedAt
        } else {
            0L
        }
    return WidgetSnapshot(
        status = statusPair.first,
        mode = statusPair.second,
        uptimeMs = uptimeMs,
        bytesUp = telemetry.tunnelStats.txBytes,
        bytesDown = telemetry.tunnelStats.rxBytes,
        restartCount = telemetry.restartCount,
    )
}

private object NoopWidgetStateRepository : WidgetStateRepository {
    private val snapshot = MutableStateFlow(WidgetSnapshot())

    override suspend fun write(snapshot: WidgetSnapshot) {
        this.snapshot.value = snapshot
    }

    override fun observe(): StateFlow<WidgetSnapshot> = snapshot.asStateFlow()

    override suspend fun snapshot(): WidgetSnapshot = snapshot.value
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ServiceStateStoreModule {
    @Binds
    @Singleton
    abstract fun bindServiceStateStore(serviceStateStore: DefaultServiceStateStore): ServiceStateStore

    @Binds
    @Singleton
    abstract fun bindOrderedServiceStateStore(serviceStateStore: DefaultServiceStateStore): OrderedServiceStateStore
}

private const val WidgetLogTag = "ServiceStateStore"
