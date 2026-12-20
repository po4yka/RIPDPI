package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.XrayProtectController
import com.poyka.ripdpi.core.runtime.LocalSocksCredentialRegistry
import com.poyka.ripdpi.core.xray.RipDpiXrayRuntime
import com.poyka.ripdpi.core.xray.StopCause
import com.poyka.ripdpi.core.xray.XrayRuntimeOwner
import com.poyka.ripdpi.data.profile.quality.PayloadFailoverPolicy
import com.poyka.ripdpi.data.status.XrayProviderConfig
import com.poyka.ripdpi.data.xray.XrayConfigRenderer
import com.poyka.ripdpi.data.xray.XrayProfile
import com.poyka.ripdpi.data.xray.XrayProviderBuildInfo
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.relay.health.CandidateMeasurementStage
import com.poyka.ripdpi.service.relay.health.CandidateRelayMeasurement
import com.poyka.ripdpi.service.relay.health.RelayProbeEndpoint
import com.poyka.ripdpi.service.session.config.CandidateConfigurationProofs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.ServerSocket
import javax.inject.Inject
import javax.inject.Singleton

/** Uses the real process-owned Xray lane without displacing a running provider. */
@Singleton
class CandidateXrayPayloadProbe internal constructor(
    private val owner: XrayRuntimeOwner,
    private val protection: ActiveProtectSocketPathProvider,
    private val environment: suspend () -> CandidateRelayProbeEnvironment,
    private val http: CandidateHttpPayloadProbe,
) : CandidateXrayMeasurements {
    @Inject
    internal constructor(
        owner: XrayRuntimeOwner,
        protection: ActiveProtectSocketPathProvider,
        configuration: CandidateRelayProbeConfiguration,
        http: CandidateHttpPayloadProbe,
    ) : this(owner, protection, configuration::capture, http)

    private val mutex = Mutex()
    private var pending: RipDpiXrayRuntime? = null
    private val cleanup = MutableStateFlow(false)
    override val cleanupPending = cleanup.asStateFlow()

    override suspend fun retryCleanup(): Boolean =
        mutex.withLock {
            val released = withContext(NonCancellable) { release() }
            currentCoroutineContext().ensureActive()
            released
        }

    override suspend fun measure(
        profile: XrayProfile,
        url: String,
    ): CandidateRelayMeasurement = measureUsing(profile, CandidateXrayHttpTimeoutMillis) { http.probe(it, url) }

    suspend fun measurePayload(
        profile: XrayProfile,
        policy: PayloadFailoverPolicy,
    ): CandidateRelayMeasurement =
        measureUsing(
            profile,
            policy.probes.size * policy.timeoutSeconds * MillisecondsPerSecond * if (policy.quality == null) 1 else 2,
        ) { http.probePayload(it, policy) }

    private suspend fun measureUsing(
        profile: XrayProfile,
        deadlineMillis: Long,
        probe: suspend (RelayProbeEndpoint) -> CandidateHttpPayloadEvidence,
    ): CandidateRelayMeasurement =
        mutex.withLock {
            if (!withContext(NonCancellable) { release() }) return@withLock CandidateRelayMeasurement.CleanupPending
            currentCoroutineContext().ensureActive()
            if (owner.isOccupied) return@withLock CandidateRelayMeasurement.Busy
            val before = environment()
            val protect = protection.captureDirectProtection()
            if (before.vpnProtectionRequired && protect == null) {
                return@withLock CandidateRelayMeasurement.EnvironmentChanged
            }
            val controller = protect ?: XrayProtectController { protection.current() == null }
            val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val candidate = profile.copy(inbound = profile.inbound.copy(listen = "127.0.0.1", port = port))
            val inboundCredentials = LocalSocksCredentials.generate()
            val rendered =
                XrayConfigRenderer().render(
                    candidate,
                    XrayProviderBuildInfo.upstreamTag,
                    inboundUsername = inboundCredentials.username,
                    inboundPassword = inboundCredentials.password,
                )
            if (rendered !is XrayConfigRenderer.Result.Success) return@withLock CandidateRelayMeasurement.Unsupported
            val runtime = RipDpiXrayRuntime(owner, XrayProviderConfig(localInboundPort = port))
            pending = runtime
            var stage = CandidateMeasurementStage.Ready
            var outcome: CandidateRelayMeasurement
            try {
                val ready =
                    withTimeoutOrNull(CandidateXrayReadyTimeoutMillis) {
                        runtime.start(rendered.config.toString(), controller)
                        runtime.awaitReady(CandidateXrayReadyTimeoutMillis)
                        true
                    } == true
                outcome =
                    if (!ready) {
                        CandidateRelayMeasurement.TimedOut(stage)
                    } else if (before != environment()) {
                        CandidateRelayMeasurement.EnvironmentChanged
                    } else {
                        stage = CandidateMeasurementStage.Http
                        LocalSocksCredentialRegistry.register("127.0.0.1", port, inboundCredentials)
                        val result =
                            try {
                                withTimeoutOrNull(
                                    deadlineMillis,
                                ) { probe(RelayProbeEndpoint("127.0.0.1", port)) }
                            } finally {
                                LocalSocksCredentialRegistry.unregister("127.0.0.1", port, inboundCredentials)
                            }
                        when {
                            result == null || (!result.succeeded && result.timedOut) -> {
                                CandidateRelayMeasurement.TimedOut(stage)
                            }

                            !result.succeeded -> {
                                CandidateRelayMeasurement.Failed(stage)
                            }

                            before != environment() -> {
                                CandidateRelayMeasurement.EnvironmentChanged
                            }

                            else -> {
                                CandidateRelayMeasurement.Succeeded(
                                    result.latencyMillis,
                                    CandidateConfigurationProofs.xray(rendered.config.toString()),
                                    result.quality,
                                )
                            }
                        }
                    }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { release() }
                throw cancelled
            } catch (_: Exception) {
                outcome = CandidateRelayMeasurement.Failed(stage)
            }
            val released = withContext(NonCancellable) { release() }
            currentCoroutineContext().ensureActive()
            if (released) outcome else CandidateRelayMeasurement.CleanupPending
        }

    private suspend fun release(): Boolean {
        val runtime = pending ?: return true
        val result =
            try {
                runtime.stop(CandidateXrayStopTimeoutMillis)
            } catch (_: Exception) {
                StopCause.Pending
            }
        val released = result == StopCause.Clean || result == StopCause.AlreadyStopped
        if (released) pending = null
        cleanup.value = !released
        return released
    }
}

private const val CandidateXrayReadyTimeoutMillis = 5_000L

// Two attempts of the 15 s HTTP call timeout: a transient failure is retried once.
private const val CandidateXrayHttpTimeoutMillis = 30_000L
private const val CandidateXrayStopTimeoutMillis = 5_000L

private const val MillisecondsPerSecond = 1_000L
