package com.poyka.ripdpi.subscription.selector.probe

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.mapRelayProfile
import com.poyka.ripdpi.data.profile.quality.ProfileQualityReason
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.service.relay.health.CandidateRelayMeasurement
import com.poyka.ripdpi.service.runtime.activation.CandidateRelayPayloadProbe
import com.poyka.ripdpi.service.telemetry.fieldreport.FieldReportLedger
import com.poyka.ripdpi.subscription.selector.MemberLatencyProbe
import com.poyka.ripdpi.subscription.selector.MemberProbeResult
import com.poyka.ripdpi.subscription.selector.MemberProbeTarget
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RelayPayloadMemberLatencyProbe
    @Inject
    constructor(
        private val payloadProbe: CandidateRelayPayloadProbe,
        private val fieldReports: FieldReportLedger,
        private val clock: AppClock,
    ) : MemberLatencyProbe {
        override suspend fun measure(
            profile: ProxyProfile,
            target: MemberProbeTarget,
        ): MemberProbeResult? {
            val mapped =
                try {
                    mapRelayProfile(profile)
                } catch (_: IllegalArgumentException) {
                    null
                } ?: return null
            val report =
                if (target.fieldReportGroupId == profile.groupId) {
                    fieldReportOrNull { fieldReports.captureProbe() }
                } else {
                    null
                }
            val startedNanos = clock.nanoTime()
            val measured =
                when (target) {
                    is MemberProbeTarget.Reachability -> {
                        payloadProbe.measure(
                            mapped.profile,
                            mapped.credentials,
                            target.url,
                        )
                    }

                    is MemberProbeTarget.Payload -> {
                        payloadProbe.measurePayload(
                            mapped.profile,
                            mapped.credentials,
                            target.policy,
                        )
                    }
                }
            val elapsedMillis = (clock.nanoTime() - startedNanos) / NanosPerMilli
            if (report != null) fieldReportOrNull { fieldReports.recordProbe(report, profile, measured, elapsedMillis) }
            return when (measured) {
                is CandidateRelayMeasurement.Succeeded -> {
                    MemberProbeResult(measured.latencyMillis, measured.quality)
                }

                CandidateRelayMeasurement.CleanupPending, CandidateRelayMeasurement.Busy -> {
                    MemberProbeResult(null, reason = ProfileQualityReason.CleanupPending)
                }

                CandidateRelayMeasurement.EnvironmentChanged -> {
                    MemberProbeResult(null, reason = ProfileQualityReason.ScopeChanged)
                }

                else -> {
                    null
                }
            }
        }
    }

// An opt-in report must never fail the selector probe that it observes.
private suspend fun <T> fieldReportOrNull(operation: suspend () -> T): T? =
    try {
        operation()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (
        @Suppress("TooGenericExceptionCaught") ignored: Exception,
    ) {
        Logger.withTag("field-report").w { "field report probe evidence failed: ${ignored.javaClass.simpleName}" }
        null
    }

private const val NanosPerMilli = 1_000_000L
