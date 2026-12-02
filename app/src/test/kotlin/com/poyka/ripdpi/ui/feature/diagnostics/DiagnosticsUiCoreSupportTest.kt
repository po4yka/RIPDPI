package com.poyka.ripdpi.ui.feature.diagnostics

import android.content.res.Configuration
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectModeVerdictResult
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.DirectModeVerdict
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanTerminationReason
import com.poyka.ripdpi.diagnostics.model.scan.BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.labelResource
import com.poyka.ripdpi.ui.feature.diagnostics.network.labelResource
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class DiagnosticsUiCoreSupportTest {
    @Test
    fun `canonical connectivity counts are localized without changing counts`() {
        val resolver =
            object : StringResolver {
                override fun getQuantityString(
                    resId: Int,
                    quantity: Int,
                    vararg formatArgs: Any,
                ): String =
                    org.robolectric.RuntimeEnvironment
                        .getApplication()
                        .resources
                        .getQuantityString(resId, quantity, *formatArgs)

                override fun getString(
                    resId: Int,
                    vararg formatArgs: Any,
                ): String {
                    val label =
                        when (resId) {
                            R.string.diagnostics_scan_count_completed_format -> "Завершено"
                            R.string.diagnostics_scan_count_healthy_format -> "Без проблем"
                            R.string.diagnostics_scan_count_attention_format -> "Требуют внимания"
                            R.string.diagnostics_scan_count_failed_format -> "С ошибкой"
                            R.string.diagnostics_scan_count_inconclusive_format -> "Без заключения"
                            else -> error("Unexpected resource: $resId")
                        }
                    return "$label: ${formatArgs.single()}"
                }
            }
        assertEquals(
            "Завершено: 21 · Без проблем: 21",
            resolver.localizeConnectivitySummary("21 completed · 21 healthy"),
        )
        assertEquals(
            "Завершено: 10 · Без проблем: 4 · Требуют внимания: 2 · С ошибкой: 3 · Без заключения: 1",
            resolver.localizeConnectivitySummary("10 completed · 4 healthy · 2 attention · 3 failed · 1 inconclusive"),
        )
        assertEquals("Завершено: 0 · Без проблем: 0", resolver.localizeConnectivitySummary("0 completed · 0 healthy"))
    }

    @Test
    fun `noncanonical native and custom summaries are preserved`() {
        val resolver = testStringResolver()
        listOf(
            "Custom completion",
            "Strategy probe finished",
            "DNS fallback completed",
            "21 completed",
            "21 completed · 20 healthy extra",
        ).forEach { summary -> assertEquals(summary, resolver.localizeConnectivitySummary(summary)) }
    }

    @Test
    fun `format timestamp uses injected zone`() {
        val support =
            testDiagnosticsUiCoreSupport(
                object : DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()) {
                    override val locale: Locale = Locale.US
                    override val timestampLocale: Locale = Locale.US
                    override val zoneId: ZoneId = ZoneId.of("America/New_York")
                    override val is24HourFormat: Boolean = true
                },
            )

        assertEquals("Dec 31, 19:00", support.formatTimestamp(0L))
    }

    @Test
    fun `human timestamps and numbers follow current context locale`() {
        val application = RuntimeEnvironment.getApplication()
        val support =
            testDiagnosticsUiCoreSupport(
                object : DiagnosticsUiFormatter(application) {
                    override val zoneId: ZoneId = ZoneId.of("UTC")
                    override val is24HourFormat: Boolean = true
                },
            )
        val configuration = Configuration(application.resources.configuration)
        listOf(
            "ru" to "10 окт., 00:00",
            "fa" to "۱۰ اکتبر، ۰:۰۰",
            "en" to "Oct 10, 00:00",
        ).forEach { (tag, expected) ->
            RuntimeEnvironment.setQualifiers("+$tag")
            assertEquals(expected, support.formatTimestamp(1_791_590_400_000L))
        }
        assertEquals("1.5 kB", support.formatBytes(1_500L))
        assertEquals("1.5 Kbps", support.formatBps(1_500L))
    }

    @Test
    fun `formatters use injected locale`() {
        val support =
            testDiagnosticsUiCoreSupport(
                object : DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()) {
                    override val locale: Locale = Locale.FRANCE
                    override val zoneId: ZoneId = ZoneId.of("UTC")
                },
            )

        assertEquals("1,5 Kbps", support.formatBps(1_500L))
        assertEquals("2h 05m", support.formatDurationMs(7_500_000L))
    }

    @Test
    fun `probe tone uses canonical taxonomy`() {
        val support = testDiagnosticsUiCoreSupport()

        assertEquals(
            DiagnosticsTone.Positive,
            support.toneForProbeOutcome("dns_integrity", ScanPathMode.RAW_PATH, "dns_match"),
        )
        assertEquals(
            DiagnosticsTone.Warning,
            support.toneForProbeOutcome("dns_integrity", ScanPathMode.RAW_PATH, "udp_blocked"),
        )
        assertEquals(
            DiagnosticsTone.Negative,
            support.toneForProbeOutcome("network_environment", ScanPathMode.RAW_PATH, "network_unavailable"),
        )
    }

    @Test
    fun `session row tone comes from report results before status`() {
        val support = testDiagnosticsUiCoreSupport()
        val session =
            DiagnosticScanSession(
                id = "session-1",
                profileId = "profile-1",
                pathMode = ScanPathMode.RAW_PATH.name,
                serviceMode = "VPN",
                status = "completed",
                summary = "Completed",
                report =
                    DiagnosticsSessionProjection(
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "tcp_fat_header",
                                    target = "1.1.1.1:443 (Cloudflare)",
                                    outcome = "whitelist_sni_failed",
                                ),
                            ),
                    ),
                startedAt = 0L,
                finishedAt = 1L,
            )

        assertEquals(DiagnosticsTone.Negative, support.toSessionRowUiModel(session).tone)
    }

    @Test
    fun `session row projects top level completion and termination instead of completed lifecycle`() {
        val support = testDiagnosticsUiCoreSupport()
        val reasonLabels =
            mapOf(
                ScanTerminationReason.NETWORK_UNAVAILABLE to R.string.diagnostics_scan_termination_network_unavailable,
                ScanTerminationReason.USER_CANCELLED to R.string.diagnostics_scan_termination_user_cancelled,
                ScanTerminationReason.DEADLINE_EXCEEDED to R.string.diagnostics_scan_termination_deadline_exceeded,
                ScanTerminationReason.ENGINE_ERROR to R.string.diagnostics_scan_termination_engine_error,
                ScanTerminationReason.WORKER_PANICKED to R.string.diagnostics_scan_termination_worker_panicked,
            )

        reasonLabels.forEach { (reason, labelResource) ->
            val row =
                support.toSessionRowUiModel(
                    completionSession(
                        completionKind = ScanCompletionKind.TERMINATED,
                        terminationReason = reason,
                    ),
                )

            assertEquals("string-$labelResource", row.completionLabel)
            assertEquals(
                when (reason) {
                    ScanTerminationReason.USER_CANCELLED -> DiagnosticsTone.Neutral
                    ScanTerminationReason.DEADLINE_EXCEEDED -> DiagnosticsTone.Warning
                    else -> DiagnosticsTone.Negative
                },
                row.tone,
            )
        }

        val partial = support.toSessionRowUiModel(completionSession(ScanCompletionKind.PARTIAL_RESULTS))
        assertEquals("string-${R.string.diagnostics_scan_completion_partial_results}", partial.completionLabel)
        assertEquals(DiagnosticsTone.Warning, partial.tone)
    }

    @Test
    fun `partial completion preserves availability and reason severity`() {
        val resolver =
            object : StringResolver {
                override fun getQuantityString(
                    resId: Int,
                    quantity: Int,
                    vararg formatArgs: Any,
                ): String =
                    org.robolectric.RuntimeEnvironment
                        .getApplication()
                        .resources
                        .getQuantityString(resId, quantity, *formatArgs)

                override fun getString(
                    resId: Int,
                    vararg formatArgs: Any,
                ): String =
                    when (resId) {
                        R.string.diagnostics_scan_completion_partial_results -> {
                            "Partial results"
                        }

                        R.string.diagnostics_scan_completion_partial_with_reason_format -> {
                            "Partial results · ${formatArgs.single()}"
                        }

                        R.string.diagnostics_scan_termination_user_cancelled -> {
                            "Cancelled by user"
                        }

                        R.string.diagnostics_scan_termination_deadline_exceeded -> {
                            "Time limit reached"
                        }

                        R.string.diagnostics_scan_termination_worker_panicked -> {
                            "Worker process failed"
                        }

                        else -> {
                            "string-$resId"
                        }
                    }
            }
        val support = DiagnosticsUiCoreSupport(DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()), resolver)
        val expectations =
            mapOf(
                ScanTerminationReason.USER_CANCELLED to
                    Pair("Cancelled by user", DiagnosticsTone.Neutral),
                ScanTerminationReason.DEADLINE_EXCEEDED to
                    Pair("Time limit reached", DiagnosticsTone.Warning),
                ScanTerminationReason.WORKER_PANICKED to
                    Pair("Worker process failed", DiagnosticsTone.Negative),
            )

        expectations.forEach { (reason, expectation) ->
            val session = completionSession(ScanCompletionKind.PARTIAL_RESULTS, reason)
            val row = support.toSessionRowUiModel(session)

            assertEquals("Partial results", row.completionLabel)
            assertEquals("Partial results · ${expectation.first}", support.displaySessionSummary(resolver, session))
            assertEquals(expectation.second, row.tone)
        }
    }

    @Test
    fun `hidden probe cancellation summary wins over partial report projection`() {
        val support = testDiagnosticsUiCoreSupport()
        val session =
            completionSession(
                completionKind = ScanCompletionKind.PARTIAL_RESULTS,
                terminationReason = ScanTerminationReason.USER_CANCELLED,
            ).copy(summary = BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary)

        assertEquals(
            "string-${R.string.diagnostics_hidden_probe_canceled_summary}",
            support.displaySessionSummary(testStringResolver(), session),
        )
    }

    @Test
    fun `event level tone uses explicit mapping`() {
        val support = testDiagnosticsUiCoreSupport()

        assertEquals(DiagnosticsTone.Info, support.toneForEventLevel("info"))
        assertEquals(DiagnosticsTone.Warning, support.toneForEventLevel("warn"))
        assertEquals(DiagnosticsTone.Negative, support.toneForEventLevel("error"))
    }

    @Test
    fun `session row exposes owned stack launch target when verdict requires owned stack`() {
        val support = testDiagnosticsUiCoreSupport()
        val session =
            DiagnosticScanSession(
                id = "session-owned-stack",
                profileId = "profile-1",
                pathMode = ScanPathMode.RAW_PATH.name,
                serviceMode = "VPN",
                status = "completed",
                summary = "Owned stack required",
                report =
                    DiagnosticsSessionProjection(
                        directModeVerdict =
                            DirectModeVerdict(
                                result = DirectModeVerdictResult.OWNED_STACK_ONLY,
                                authority = "example.org:443",
                            ),
                    ),
                startedAt = 0L,
                finishedAt = 1L,
            )

        val row = support.toSessionRowUiModel(session)

        assertEquals("https://example.org:443/", row.ownedStackLaunchUrl)
        assertEquals(true, row.ownedStackOnly)
        assertEquals(DirectModeVerdictResult.OWNED_STACK_ONLY, row.directModeResult)
        assertEquals(null, row.directModeReasonCode)
        assertEquals(null, row.directTransportClass)
    }

    @Test
    fun `session row preserves transport verdict metadata for remediation branching`() {
        val support = testDiagnosticsUiCoreSupport()
        val session =
            DiagnosticScanSession(
                id = "session-transport",
                profileId = "profile-1",
                pathMode = ScanPathMode.RAW_PATH.name,
                serviceMode = "VPN",
                status = "completed",
                summary = "Direct mode unavailable",
                report =
                    DiagnosticsSessionProjection(
                        directModeVerdict =
                            DirectModeVerdict(
                                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                                reasonCode = DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE,
                                transportClass = DirectTransportClass.SNI_TLS_SUSPECT,
                            ),
                    ),
                startedAt = 0L,
                finishedAt = 1L,
            )

        val row = support.toSessionRowUiModel(session)

        assertEquals(DirectModeVerdictResult.NO_DIRECT_SOLUTION, row.directModeResult)
        assertEquals(DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE, row.directModeReasonCode)
        assertEquals(DirectTransportClass.SNI_TLS_SUSPECT, row.directTransportClass)
    }

    private fun completionSession(
        completionKind: ScanCompletionKind,
        terminationReason: ScanTerminationReason? = null,
    ) = DiagnosticScanSession(
        id = "session-completion",
        profileId = "profile-1",
        pathMode = ScanPathMode.RAW_PATH.name,
        serviceMode = "VPN",
        status = "completed",
        summary = "Lifecycle completed",
        report =
            DiagnosticsSessionProjection(
                completionKind = completionKind,
                terminationReason = terminationReason,
            ),
        startedAt = 0L,
        finishedAt = 1L,
    )
}
