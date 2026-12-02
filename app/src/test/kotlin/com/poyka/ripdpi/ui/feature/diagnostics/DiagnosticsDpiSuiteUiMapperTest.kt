package com.poyka.ripdpi.ui.feature.diagnostics

import android.app.Application
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.data.diagnostics.network.DiagnosticsTlsClientState
import com.poyka.ripdpi.diagnostics.dpi.QuicFingerprint
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeOutcome
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeResult
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeSample
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeStartFailure
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityDomainResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqProbeResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqVerdict
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrLookupAttempt
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrOutcome
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrSource
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptResult
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.ProbeStats
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramProbeStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestResult
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestVerdict
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeKind
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniFailure
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.CompatibleSni
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Verdict
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.tools.toUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DiagnosticsDpiSuiteUiMapperTest {
    private val stringResolver = ResourceStringResolver()

    @Test
    fun dnsRowShowsDoqDisagreementAndMissingCoverage() {
        val dns =
            DnsIntegrityDomainResult("example.test", DnsIntegrityVerdict.DNS_OK, emptyList(), emptySet(), emptySet())
        val doq =
            DoqProbeResult("Resolver", "127.0.0.1", dns.domain, DoqVerdict.DOQ_INTEGRITY_DIVERGENT, emptyList(), 1)
        val result = DnsIntegrityResult(listOf(dns), emptySet(), 0, listOf(doq), doqExpectedChecks = 2)
        val row = DpiSuiteProbeResult.DnsIntegrity(result).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals(DiagnosticsTone.Warning, row.tone)
        assertTrue(row.detail.contains("DoQ checks 1/2"))
        assertEquals("doq integrity divergent", row.detailRows.single().label)
        assertEquals("1", row.detailRows.single().detail)
    }

    @Test
    fun redirectCandidateAndMatchedPageShowTheirEvidenceInBothReports() {
        val ok = AttemptResult(AttemptStatus.OK)
        val redirect =
            AttemptResult(
                AttemptStatus.REDIR_SUSPICIOUS,
                statusCode = 302,
                detail = "http://192.0.2.9/?session=secret",
                dnsStubCandidate = true,
            )
        val weak = DomainReachabilityResult("one.test", emptyList(), ok, ok, redirect, DomainVerdict.BLOCKED)
        val confirmed =
            weak.copy(
                domain = "two.test",
                verdict = DomainVerdict.ISP_PAGE,
                http = AttemptResult(AttemptStatus.ISP_PAGE, statusCode = 200, blockpageFingerprint = "mts_block"),
            )
        val results = listOf(weak, confirmed)
        val rows = results.toUiModel(1, stringResolver).rows
        assertEquals("suspicious redirect", rows.first().verdict)
        assertEquals("suspicious redirect · 302 · 192.0.2.9 · DNS candidate", rows.first().http)
        assertEquals("ISP block page · 200 · Signature mts_block", rows.last().http)
        val suite = DpiSuiteProbeResult.DomainReachability(results).toDpiSuiteProbeRowUiModel(stringResolver)
        assertEquals(listOf("one.test · Plain HTTP", "two.test · Plain HTTP"), suite.detailRows.map { it.label })
        assertEquals(rows.map { it.http }, suite.detailRows.map { it.detail })
    }

    @Test
    fun schemeRelativeRedirectShowsOnlyItsHost() {
        val redirect =
            AttemptResult(
                AttemptStatus.REDIR_SUSPICIOUS,
                statusCode = 302,
                detail = "//user:secret@203.0.113.10/path?token=secret#private",
            )

        assertEquals("suspicious redirect · 302 · 203.0.113.10", redirect.displayLabel(stringResolver))
    }

    @Test
    fun domainReachabilityRowIncludesDiagnosticTlsFallbackState() {
        val row =
            DpiSuiteProbeResult
                .DomainReachability(
                    listOf(
                        DomainReachabilityResult(
                            domain = "example.com",
                            resolvedIps = listOf("93.184.216.34"),
                            tls13 = AttemptResult(AttemptStatus.OK),
                            tls12 = AttemptResult(AttemptStatus.OK),
                            http = AttemptResult(AttemptStatus.OK),
                            verdict = DomainVerdict.OK,
                            tlsClientState = fallbackTlsState(),
                        ),
                    ),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertTrue(row.detailRows.any { detail -> detail.label == "TLS profile" && detail.detail == "chrome_stable" })
        assertEquals(
            DiagnosticsTone.Warning,
            row.detailRows.first { detail -> detail.label == "TLS mode" }.tone,
        )
    }

    @Test
    fun tcp16RowIncludesDiagnosticTlsFallbackState() {
        val row =
            DpiSuiteProbeResult
                .Tcp16(
                    listOf(
                        Tcp16ProbeResult(
                            targetId = "target",
                            asn = "AS64500",
                            provider = "Example",
                            ip = "192.0.2.1",
                            port = 443,
                            alive = true,
                            verdict = Tcp16Verdict.OK,
                            meanResponseMs = 20,
                            errorDetail = null,
                            connectionCount = 1,
                            tlsClientState = fallbackTlsState(),
                        ),
                    ),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertTrue(
            row.detailRows.any { detail ->
                detail.label == "TLS mode" && detail.detail == "Android template fallback"
            },
        )
    }

    @Test
    fun failedAndUnsupportedTcp16TargetsDoNotGetAnOkStatus() {
        val row =
            DpiSuiteProbeResult
                .Tcp16(
                    listOf(
                        Tcp16ProbeResult(
                            targetId = "target",
                            asn = "AS64500",
                            provider = "Example",
                            ip = "192.0.2.1",
                            port = 80,
                            alive = false,
                            verdict = Tcp16Verdict.UNSUPPORTED,
                            meanResponseMs = null,
                            errorDetail = null,
                            connectionCount = 0,
                        ),
                    ),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals("Inconclusive", row.status)
        assertEquals("Completed TCP16 trains: 0/1", row.detail)
        assertEquals("Not supported", row.detailRows.single().detail)
    }

    @Test
    fun emptySniComparisonReportsNoCompatibleNames() {
        val result = AllowlistSniResult("AS64500", "Example", "192.0.2.1", emptyList(), 3)

        val row =
            DpiSuiteProbeResult
                .AllowlistSni(
                    mapOf(result.asn to result),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals(DiagnosticsTone.Neutral, row.detailRows.single().tone)
        assertEquals("192.0.2.1:443", row.detailRows.single().label)
        assertTrue(row.status.equals("none", ignoreCase = true))
    }

    @Test
    fun timedOutSniComparisonKeepsTheCandidatesAlreadyMeasured() {
        val result =
            AllowlistSniResult(
                asn = "AS64500",
                provider = "Example",
                ip = "192.0.2.1",
                compatibleSnis = listOf(CompatibleSni("candidate.example", 1)),
                triedCount = 3,
                failure = AllowlistSniFailure.SEARCH_TIMED_OUT,
            )

        val row =
            DpiSuiteProbeResult
                .AllowlistSni(
                    mapOf(result.asn to result),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals("partial", row.status)
        assertEquals(DiagnosticsTone.Warning, row.detailRows.single().tone)
        assertEquals("candidate.example | Timed out", row.detailRows.single().detail)
    }

    @Test
    fun telegramShowsBothDirectionsAndTheUploadHttpStatus() {
        val result =
            TelegramTestResult(
                verdict = TelegramTestVerdict.PARTIAL,
                download = ProbeStats(TelegramProbeStatus.OK, 33, 25, 1320, 1440),
                upload = ProbeStats(TelegramProbeStatus.ERROR, 50, 12, 4166, 4166, httpStatus = 413),
                dcResults = emptyList(),
            )

        val row = DpiSuiteProbeResult.Telegram(result).toDpiSuiteProbeRowUiModel(stringResolver)

        assertTrue(
            row.detailRows
                .first()
                .detail
                .contains("Body received: 33 bytes"),
        )
        assertTrue(
            row.detailRows
                .last()
                .detail
                .contains("Upload payload written by client: 50 bytes"),
        )
        assertTrue(
            row.detailRows
                .last()
                .detail
                .contains("HTTP status: 413"),
        )
    }

    @Test
    fun quicRowShowsReplyKindsAndTheirDelays() {
        val row =
            DpiSuiteProbeResult
                .QuicH3(
                    listOf(
                        QuicProbeResult(
                            target = "example.test",
                            peerAddress = "192.0.2.1",
                            attempts =
                                mapOf(
                                    QuicFingerprint.CHROME_120 to listOf(QuicProbeSample(QuicProbeOutcome.NO_RESPONSE)),
                                    QuicFingerprint.FIREFOX_121 to
                                        listOf(QuicProbeSample(QuicProbeOutcome.INITIAL_CRYPTO, latencyMs = 42)),
                                    QuicFingerprint.GENERIC_V1 to listOf(QuicProbeSample(QuicProbeOutcome.RETRY)),
                                    QuicFingerprint.VN_PROBE to
                                        listOf(QuicProbeSample(QuicProbeOutcome.VERSION_NEGOTIATION)),
                                ),
                        ),
                    ),
                    skippedTargetCount = 2,
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals(DpiProbeKind.QUIC_H3, row.kind)
        assertEquals("QUIC Initial/VN", row.label)
        assertEquals("partial", row.status)
        assertEquals("Targets with complete Initial/VN replies: 0/3 · Not measured: 2", row.detail)
        val target = row.detailRows.single()
        assertEquals("example.test · 192.0.2.1", target.label)
        assertEquals(
            "Template A Timed out | Template B Initial + CRYPTO (42 ms) | Generic Retry | VN Observed",
            target.detail,
        )
        assertEquals(DiagnosticsTone.Warning, target.tone)
    }

    @Test
    fun quicRowWithoutReplyEvidenceIsNeutral() {
        val noTargets = DpiSuiteProbeResult.QuicH3(emptyList()).toDpiSuiteProbeRowUiModel(stringResolver)
        assertEquals("inconclusive", noTargets.status)
        assertEquals(DiagnosticsTone.Neutral, noTargets.tone)

        val dnsFailure =
            DpiSuiteProbeResult
                .QuicH3(listOf(QuicProbeResult("invalid.test", startFailure = QuicProbeStartFailure.DNS_ERROR)))
                .toDpiSuiteProbeRowUiModel(stringResolver)
        assertEquals("inconclusive", dnsFailure.status)
        assertEquals("DNS resolution failed", dnsFailure.detailRows.single().detail)
    }

    @Test
    fun echReadinessRowIncludesPerTargetHandshakeState() {
        val row =
            DpiSuiteProbeResult
                .EchReadiness(
                    listOf(
                        EchProbeResult(
                            target = "cloudflare.com",
                            verdict = EchProbeVerdict.ECH_OK,
                            httpsRrFetched = true,
                            echConfigBytesB64 = "AQID",
                            tlsLatencyMs = 42,
                            negotiatedEch = true,
                            errorDetail = null,
                        ),
                    ),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals(DpiProbeKind.ECH_READINESS, row.kind)
        assertEquals("ECH readiness", row.label)
        assertEquals("ok", row.status)
        assertEquals("Targets that accepted ECH: 1/1", row.detail)
        assertEquals(1, row.detailRows.size)
        assertEquals("cloudflare.com", row.detailRows.single().label)
        assertEquals("ECH ok | HTTPS RR yes | negotiated yes | 42 ms", row.detailRows.single().detail)
        assertEquals(DiagnosticsTone.Positive, row.detailRows.single().tone)
    }

    @Test
    fun allUnmeasuredEchTargetsAreInconclusiveAndShowLookupEvidence() {
        val row =
            DpiSuiteProbeResult
                .EchReadiness(
                    listOf(
                        EchProbeResult(
                            target = "example.com",
                            verdict = EchProbeVerdict.ECH_LOOKUP_INCONCLUSIVE,
                            httpsRrFetched = false,
                            echConfigBytesB64 = null,
                            tlsLatencyMs = null,
                            negotiatedEch = false,
                            errorDetail = null,
                            httpsLookups =
                                listOf(
                                    HttpsRrLookupAttempt(HttpsRrSource.DOH, HttpsRrOutcome.HTTP_ERROR, null, 503),
                                    HttpsRrLookupAttempt(
                                        HttpsRrSource.SYSTEM,
                                        HttpsRrOutcome.TRANSPORT_ERROR,
                                        null,
                                        null,
                                    ),
                                ),
                        ),
                    ),
                ).toDpiSuiteProbeRowUiModel(stringResolver)

        assertEquals(DiagnosticsTone.Neutral, row.tone)
        assertEquals("Inconclusive", row.status)
        assertTrue(
            row.detailRows
                .single()
                .detail
                .contains("Transport error (HTTP 503)"),
        )
        assertTrue(
            row.detailRows
                .single()
                .detail
                .contains("System DNS: Transport error"),
        )
    }

    private fun fallbackTlsState(): DiagnosticsTlsClientState =
        DiagnosticsTlsClientState(
            profileId = "chrome_stable",
            nativeOwnedTlsAvailable = false,
            fallbackActive = true,
            fallbackReason = "android_okhttp_fingerprint_template",
        )

    private class ResourceStringResolver : StringResolver {
        override fun getQuantityString(
            resId: Int,
            quantity: Int,
            vararg formatArgs: Any,
        ): String =
            org.robolectric.RuntimeEnvironment
                .getApplication()
                .resources
                .getQuantityString(resId, quantity, *formatArgs)

        private val application: Application = RuntimeEnvironment.getApplication()

        override fun getString(
            resId: Int,
            vararg formatArgs: Any,
        ): String = application.getString(resId, *formatArgs)
    }
}
