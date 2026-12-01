package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.data.diagnostics.FieldFailureStage
import com.poyka.ripdpi.data.diagnostics.FieldStall
import com.poyka.ripdpi.data.profile.quality.PayloadFailoverPolicy
import com.poyka.ripdpi.data.profile.quality.PayloadProbeControl
import com.poyka.ripdpi.data.profile.quality.ProfileQualityMeasurement
import com.poyka.ripdpi.service.relay.health.OkHttpRelayTcpProbe
import com.poyka.ripdpi.service.relay.health.QualityHttpPayloadProbe
import com.poyka.ripdpi.service.relay.health.RelayProbeEndpoint
import com.poyka.ripdpi.service.relay.health.RelayTcpProbe
import javax.inject.Inject

/** Uses the canonical cancellable full-body HTTP verifier with the candidate's independent HTTP budget. */
class CandidateHttpPayloadProbe internal constructor(
    private val tcp: RelayTcpProbe,
    private val nanoTime: () -> Long,
    private val qualityProbe: (Long) -> QualityHttpPayloadProbe = { QualityHttpPayloadProbe(it) },
    private val strictProbe: (PayloadProbeControl, Long) -> RelayTcpProbe = { control, timeout ->
        OkHttpRelayTcpProbe(timeout, control)
    },
) {
    @Inject
    constructor() : this(OkHttpRelayTcpProbe(CandidateHttpTimeoutMillis), System::nanoTime)

    suspend fun probe(
        endpoint: RelayProbeEndpoint,
        url: String,
    ): CandidateHttpPayloadEvidence {
        var started = nanoTime()
        var result = tcp.probe(endpoint, url)
        // One dropped SYN or stalled call on a lossy path must not fail a healthy server: retry once.
        if (result.transient) {
            started = nanoTime()
            result = tcp.probe(endpoint, url)
        }
        return CandidateHttpPayloadEvidence(
            result.succeeded,
            (nanoTime() - started) / NanosecondsPerMillisecond,
            failureStage = result.failureStage,
            timedOut = result.timedOut,
        )
    }

    suspend fun probeControl(
        endpoint: RelayProbeEndpoint,
        control: PayloadProbeControl,
        timeoutMillis: Long,
    ): CandidateHttpPayloadEvidence {
        val started = nanoTime()
        val result = strictProbe(control, timeoutMillis).probe(endpoint, control.url)
        return CandidateHttpPayloadEvidence(
            result.succeeded,
            (nanoTime() - started) / NanosecondsPerMillisecond,
            failureStage = result.failureStage,
            timedOut = result.timedOut,
            receivedBytes = result.receivedBytes,
            stall = result.stall,
        )
    }

    suspend fun probePayload(
        endpoint: RelayProbeEndpoint,
        policy: PayloadFailoverPolicy,
    ): CandidateHttpPayloadEvidence {
        val started = nanoTime()
        var named: CandidateHttpPayloadEvidence? = null
        for ((index, control) in policy.probes.withIndex()) {
            val result =
                if (policy.quality != null) {
                    val quality =
                        qualityProbe(policy.timeoutSeconds * MillisecondsPerSecond)
                            .measure(endpoint, control, index)
                    CandidateHttpPayloadEvidence(
                        quality != null,
                        (nanoTime() - started) / NanosecondsPerMillisecond,
                        quality,
                    )
                } else {
                    val health =
                        strictProbe(control, policy.timeoutSeconds * MillisecondsPerSecond)
                            .probe(endpoint, control.url)
                    CandidateHttpPayloadEvidence(
                        health.succeeded,
                        (nanoTime() - started) / NanosecondsPerMillisecond,
                        failureStage = health.failureStage,
                        stall = health.stall,
                    )
                }
            if (result.succeeded) return result
            if (result.failureStage != null && (result.stall != null || named?.stall == null)) named = result
        }
        return CandidateHttpPayloadEvidence(
            false,
            (nanoTime() - started) / NanosecondsPerMillisecond,
            failureStage = named?.failureStage,
            stall = named?.stall,
        )
    }
}

data class CandidateHttpPayloadEvidence(
    val succeeded: Boolean,
    val latencyMillis: Long,
    val quality: ProfileQualityMeasurement? = null,
    /** The field-report stage of a failed probe, when the failure named one. */
    val failureStage: FieldFailureStage? = null,
    /** The last attempt failed by timeout rather than by a response or connection error. */
    val timedOut: Boolean = false,
    val receivedBytes: Long? = null,
    val stall: FieldStall? = null,
)

private const val CandidateHttpTimeoutMillis = 15_000L
private const val NanosecondsPerMillisecond = 1_000_000

private const val MillisecondsPerSecond = 1_000L
