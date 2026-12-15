package com.poyka.ripdpi.diagnostics.strategy

import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerMethod
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.FakeTlsSniModeRandomized
import com.poyka.ripdpi.data.strategy.HttpFakeProfileCloudflareGet
import com.poyka.ripdpi.data.strategy.QuicFakeProfileCompatDefault
import com.poyka.ripdpi.data.strategy.QuicFakeProfileRealisticInitial
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.TlsFakeProfileGoogleChrome
import com.poyka.ripdpi.data.strategy.UdpChainStepModel
import com.poyka.ripdpi.data.strategy.UdpFakeProfileDnsQuery
import com.poyka.ripdpi.data.strategy.effectiveTcpChainSteps
import com.poyka.ripdpi.data.strategy.effectiveUdpChainSteps
import com.poyka.ripdpi.data.strategy.isTlsPrelude
import com.poyka.ripdpi.data.strategy.setStrategyChains
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toEngineScanReportWire
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsSession
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.ScanTerminationReason
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyDesyncExecutionReceipt
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionDisposition
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionFamily
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyOffsetMarkerBase
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeAttemptExecutionEvidence
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeObservationRole
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeResponseStage
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyTlsPreludeKind
import com.poyka.ripdpi.diagnostics.model.strategy.deriveBypassStrategySignature
import com.poyka.ripdpi.diagnostics.model.strategy.stableId
import com.poyka.ripdpi.diagnostics.queries.DiagnosticsSessionQueries
import com.poyka.ripdpi.proto.ActivationFilter
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.proto.NumericRange
import com.poyka.ripdpi.proto.StrategyTcpStep
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApproachEvidenceTest {
    @Test
    fun `compatible DNS variation and successful TLS count as a healthy profile`() {
        val report =
            ScanReport(
                sessionId = "cdn",
                profileId = "profile-fast",
                pathMode = ScanPathMode.RAW_PATH,
                startedAt = 10L,
                finishedAt = 20L,
                summary = "ok",
                results =
                    listOf(
                        ProbeResult(
                            "dns_integrity",
                            "google.com",
                            "dns_compatible_divergence",
                            listOf(
                                ProbeDetail("dnsHttpsClass", "HTTPS_RR_PRESENT"),
                                ProbeDetail("comparisonScore", "10"),
                                ProbeDetail("comparisonSignals", "answer_count_divergent"),
                            ),
                        ),
                        ProbeResult("domain_reachability", "www.google.com", "tls_ok"),
                    ),
            )
        val json = diagnosticsTestJson()
        val scan =
            approachScanSession("cdn", successful = true).copy(
                reportJson = json.encodeToString(EngineScanReportWire.serializer(), report.toEngineScanReportWire()),
            )
        val summary = DiagnosticsSessionQueries.buildApproachSummaries(listOf(scan), emptyList(), json).single()
        assertEquals(1, summary.validatedSuccessCount)
        assertEquals(emptyList<String>(), summary.topFailureOutcomes)
    }

    @Test
    fun `unsettled sessions cannot confirm a profile`() {
        val scan = approachScanSession("staged", successful = true)
        val summary =
            DiagnosticsSessionQueries
                .buildApproachSummaries(
                    scanSessions = listOf(scan.copy(status = "running"), scan.copy(id = "failed", status = "failed")),
                    usageSessions = emptyList(),
                    json = diagnosticsTestJson(),
                ).single()
        assertEquals(0, summary.validatedScanCount)
        assertEquals(0, summary.validatedSuccessCount)
    }
}

class ApproachAnalyticsTest {
    @Test
    fun `approach verification state matrix preserves scan counts across runtime faults`() {
        val matrix =
            listOf(
                VerificationStateCase(
                    reports = 0,
                    successes = 0,
                    runtimeErrors = 0,
                    restarts = 0,
                    expectedState = BypassApproachVerificationState.NOT_EVALUATED,
                ),
                VerificationStateCase(
                    reports = 1,
                    successes = 0,
                    runtimeErrors = 2,
                    restarts = 1,
                    expectedState = BypassApproachVerificationState.EVALUATED_NO_SUCCESS,
                ),
                VerificationStateCase(
                    reports = 2,
                    successes = 1,
                    runtimeErrors = 3,
                    restarts = 2,
                    expectedState = BypassApproachVerificationState.EVALUATED_PARTIAL_SUCCESS,
                ),
                VerificationStateCase(
                    reports = 2,
                    successes = 2,
                    runtimeErrors = 4,
                    restarts = 3,
                    expectedState = BypassApproachVerificationState.CONFIRMED_WORKING,
                ),
            )

        matrix.forEachIndexed { index, case ->
            val summary =
                DiagnosticsSessionQueries
                    .buildApproachSummaries(
                        scanSessions =
                            (0 until case.reports).map { reportIndex ->
                                approachScanSession(
                                    id = "scan-$index-$reportIndex",
                                    successful = reportIndex < case.successes,
                                )
                            },
                        usageSessions = listOf(approachUsageSession(case.runtimeErrors, case.restarts)),
                        json = diagnosticsTestJson(),
                    ).first { it.approachId.kind == BypassApproachKind.Profile }

            assertEquals(case.expectedState, summary.verificationState)
            assertEquals(case.reports, summary.validatedScanCount)
            assertEquals(case.successes, summary.validatedSuccessCount)
            assertEquals(case.runtimeErrors.toLong(), summary.recentRuntimeHealth.totalErrors)
            assertEquals(case.restarts, summary.recentRuntimeHealth.restartCount)
        }
    }

    @Test
    fun `partial report remains incomplete evidence instead of validated`() {
        val partialSession =
            approachScanSession(id = "partial", successful = true).copy(
                reportJson =
                    diagnosticsTestJson().encodeToString(
                        EngineScanReportWire.serializer(),
                        ScanReport(
                            sessionId = "partial",
                            profileId = "profile-fast",
                            pathMode = ScanPathMode.RAW_PATH,
                            startedAt = 10L,
                            finishedAt = 20L,
                            summary = "partial",
                            completionKind = ScanCompletionKind.PARTIAL_RESULTS,
                            terminationReason = ScanTerminationReason.DEADLINE_EXCEEDED,
                            results =
                                listOf(
                                    ProbeResult(
                                        probeType = "strategy_http",
                                        target = "example.org",
                                        outcome = "http_ok",
                                    ),
                                ),
                        ).toEngineScanReportWire(),
                    ),
            )

        val summary =
            DiagnosticsSessionQueries
                .buildApproachSummaries(
                    scanSessions = listOf(partialSession),
                    usageSessions = emptyList(),
                    json = diagnosticsTestJson(),
                ).first { it.approachId.kind == BypassApproachKind.Profile }

        assertEquals(
            Triple(BypassApproachVerificationState.INCOMPLETE_EVIDENCE, 0, null),
            Triple(summary.verificationState, summary.validatedScanCount, summary.lastValidatedResult),
        )
    }

    @Test
    fun `raw candidate success does not confirm the active strategy`() {
        val signature =
            BypassStrategySignature(
                mode = "VPN",
                configSource = "ui",
                hostAutolearn = "disabled",
                desyncMethod = "split",
                chainSummary = "tcp: split(host+1)",
                tcpStrategyFamily = "split",
                protocolToggles = listOf("HTTPS"),
                tlsRecordSplitEnabled = false,
                splitMarker = "host+1",
            )
        val strategyId = signature.stableId()
        val report =
            ScanReport(
                sessionId = "raw-candidate",
                profileId = "automatic-probing",
                pathMode = ScanPathMode.RAW_PATH,
                startedAt = 10L,
                finishedAt = 20L,
                summary = "candidate path responded",
                strategyProbeReport =
                    StrategyProbeReport(
                        suiteId = "quick_v1",
                        tcpCandidates = listOf(appliedRawBaseline()),
                    ),
            )
        val session =
            diagnosticsSession(
                id = report.sessionId,
                profileId = report.profileId,
                pathMode = report.pathMode.name,
                summary = report.summary,
                reportJson =
                    diagnosticsTestJson().encodeToString(
                        EngineScanReportWire.serializer(),
                        report.toEngineScanReportWire(),
                    ),
            ).copy(
                strategyId = strategyId,
                strategyLabel = "split(host+1)",
                strategyJson = diagnosticsTestJson().encodeToString(BypassStrategySignature.serializer(), signature),
            )

        val summary =
            DiagnosticsSessionQueries
                .buildApproachSummaries(
                    scanSessions = listOf(session),
                    usageSessions = emptyList(),
                    json = diagnosticsTestJson(),
                ).single { it.approachId.kind == BypassApproachKind.Strategy }

        assertEquals(
            CurrentStrategyCandidateVerdict.WORKING_ON_TESTED_CANDIDATE_PATH,
            summary.currentStrategyAssessment?.candidateVerdict,
        )
        assertEquals(ActiveStrategyPathOutcome.UNVERIFIED, summary.currentStrategyAssessment?.activePathOutcome)
        assertEquals(BypassApproachVerificationState.INCOMPLETE_EVIDENCE, summary.verificationState)
        assertEquals(0, summary.validatedScanCount)
        assertEquals(0, summary.validatedSuccessCount)
    }

    @Test
    fun `deriveBypassStrategySignature includes fake tls profile when active`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(true)
                .setDesyncHttps(true)
                .withPrimaryTcpStep(TcpChainStepKind.Fake)
                .setFakeTlsUseOriginal(true)
                .setFakeTlsRandomize(true)
                .setFakeTlsDupSessionId(true)
                .setFakeTlsPadEncap(true)
                .setFakeTlsSize(-24)
                .setFakeTlsSniMode(FakeTlsSniModeRandomized)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "2")

        assertEquals("randomized", signature.fakeSniMode)
        assertNull(signature.fakeSniValue)
        assertEquals("original", signature.fakeTlsBaseMode)
        assertEquals(listOf("rand", "dupsid", "padencap"), signature.fakeTlsMods)
        assertEquals(-24, signature.fakeTlsSize)
    }

    @Test
    fun `deriveBypassStrategySignature includes fixed fake sni value when active`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(true)
                .setDesyncHttps(true)
                .withPrimaryTcpStep(TcpChainStepKind.Fake)
                .setFakeSni("alt.example.org")
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "1")

        assertEquals("fixed", signature.fakeSniMode)
        assertEquals("alt.example.org", signature.fakeSniValue)
    }

    @Test
    fun `deriveBypassStrategySignature omits fake tls profile when inactive`() {
        val signature =
            deriveBypassStrategySignature(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRipdpiMode("vpn")
                        .setDesyncHttp(true)
                        .setDesyncHttps(true)
                        .withPrimaryTcpStep(TcpChainStepKind.Disorder)
                        .build(),
                routeGroup = null,
            )

        assertNull(signature.fakeSniMode)
        assertNull(signature.fakeSniValue)
        assertNull(signature.fakeTlsBaseMode)
        assertEquals(emptyList<String>(), signature.fakeTlsMods)
        assertNull(signature.fakeTlsSize)
    }

    @Test
    fun `deriveBypassStrategySignature groups active http parser evasions`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setHostMixedCase(true)
                .setDomainMixedCase(true)
                .setHostRemoveSpaces(true)
                .setHttpUnixEol(true)
                .setHttpMethodEol(true)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "12")

        assertEquals(
            listOf("host_mixed_case", "domain_mixed_case", "host_remove_spaces", "unix_eol", "method_eol"),
            signature.httpParserEvasions,
        )
    }

    @Test
    fun `deriveBypassStrategySignature omits http parser evasions in command line mode`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setEnableCmdSettings(true)
                .setHostMixedCase(true)
                .setDomainMixedCase(true)
                .setHostRemoveSpaces(true)
                .setHttpUnixEol(true)
                .setHttpMethodEol(true)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "13")

        assertTrue(signature.httpParserEvasions.isEmpty())
    }

    @Test
    fun `deriveBypassStrategySignature includes adaptive fake ttl fields`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .withPrimaryTcpStep(TcpChainStepKind.Fake)
                .setAdaptiveFakeTtlEnabled(true)
                .setAdaptiveFakeTtlDelta(DefaultAdaptiveFakeTtlDelta)
                .setAdaptiveFakeTtlMin(3)
                .setAdaptiveFakeTtlMax(12)
                .setAdaptiveFakeTtlFallback(9)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "17")

        assertEquals("adaptive", signature.fakeTtlMode)
        assertEquals("3-12", signature.adaptiveFakeTtlWindow)
        assertEquals(9, signature.adaptiveFakeTtlFallback)
        assertNull(signature.adaptiveFakeTtlBias)
    }

    @Test
    fun `deriveBypassStrategySignature includes adaptive fake ttl custom bias`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .withPrimaryTcpStep(TcpChainStepKind.Fake)
                .setAdaptiveFakeTtlEnabled(true)
                .setAdaptiveFakeTtlDelta(2)
                .setAdaptiveFakeTtlMin(4)
                .setAdaptiveFakeTtlMax(16)
                .setAdaptiveFakeTtlFallback(11)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "18")

        assertEquals("adaptive_custom", signature.fakeTtlMode)
        assertEquals("4-16", signature.adaptiveFakeTtlWindow)
        assertEquals(11, signature.adaptiveFakeTtlFallback)
        assertEquals(2, signature.adaptiveFakeTtlBias)
    }

    @Test
    fun `deriveBypassStrategySignature omits adaptive fake ttl fields in command line mode`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setEnableCmdSettings(true)
                .withPrimaryTcpStep(TcpChainStepKind.Fake)
                .setAdaptiveFakeTtlEnabled(true)
                .setAdaptiveFakeTtlDelta(2)
                .setAdaptiveFakeTtlMin(4)
                .setAdaptiveFakeTtlMax(16)
                .setAdaptiveFakeTtlFallback(11)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "19")

        assertNull(signature.fakeTtlMode)
        assertNull(signature.adaptiveFakeTtlWindow)
        assertNull(signature.adaptiveFakeTtlFallback)
        assertNull(signature.adaptiveFakeTtlBias)
    }

    @Test
    fun `deriveBypassStrategySignature preserves hostfake chain without fake tls profile`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(true)
                .setDesyncHttps(true)
                .addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("tlsrec")
                        .setMarker("extlen")
                        .build(),
                ).addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("hostfake")
                        .setMarker("endhost+8")
                        .setMidhostMarker("midsld")
                        .setFakeHostTemplate("googlevideo.com")
                        .build(),
                ).addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("split")
                        .setMarker("midsld")
                        .build(),
                ).build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "4")

        assertEquals(
            "tcp: tlsrec(extlen) -> hostfake(endhost+8 midhost=midsld host=googlevideo.com) -> split(midsld)",
            signature.chainSummary,
        )
        assertEquals("fake", signature.desyncMethod)
        assertEquals("extlen", signature.tlsRecordMarker)
        assertEquals("endhost+8", signature.splitMarker)
        assertNull(signature.fakeSniMode)
        assertTrue(signature.fakeTlsMods.isEmpty())
        assertNull(signature.fakeTlsBaseMode)
        assertNull(signature.fakeTlsSize)
    }

    @Test
    fun `deriveBypassStrategySignature treats fakedsplit as fake payload consumer`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttps(true)
                .addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("fakedsplit")
                        .setMarker("host+1")
                        .build(),
                ).setFakeTlsUseOriginal(true)
                .setFakeTlsDupSessionId(true)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "21")

        assertEquals("tcp: fakedsplit(host+1)", signature.chainSummary)
        assertEquals("original", signature.fakeTlsBaseMode)
        assertEquals(listOf("dupsid"), signature.fakeTlsMods)
    }

    @Test
    fun `deriveBypassStrategySignature treats seqovl profile as fake payload consumer`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttps(true)
                .addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("tlsrec")
                        .setMarker("extlen")
                        .build(),
                ).addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("seqovl")
                        .setMarker("midsld")
                        .setOverlapSize(12)
                        .setFakeMode("profile")
                        .build(),
                ).setFakeTlsUseOriginal(true)
                .setFakeTlsDupSessionId(true)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "22")

        assertEquals("tcp: tlsrec(extlen) -> seqovl(midsld overlap=12 fake=profile)", signature.chainSummary)
        assertEquals("seqovl", signature.desyncMethod)
        assertEquals("original", signature.fakeTlsBaseMode)
        assertEquals(listOf("dupsid"), signature.fakeTlsMods)
    }

    @Test
    fun `deriveBypassStrategySignature treats tlsrandrec as tls prelude`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(true)
                .setDesyncHttps(true)
                .addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("tlsrandrec")
                        .setMarker("sniext+4")
                        .setFragmentCount(5)
                        .setMinFragmentSize(24)
                        .setMaxFragmentSize(48)
                        .build(),
                ).addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("split")
                        .setMarker("host+1")
                        .build(),
                ).build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "6")

        assertTrue(signature.tlsRecordSplitEnabled)
        assertEquals(StrategyTlsPreludeKind.TLS_RAND_REC, signature.tlsPreludeKind)
        assertEquals("sniext+4", signature.tlsRecordMarker)
        assertEquals("host+1", signature.splitMarker)
        assertEquals(
            "tcp: tlsrandrec(sniext+4 count=5 min=24 max=48) -> split(host+1)",
            signature.chainSummary,
        )
    }

    @Test
    fun `deriveBypassStrategySignature includes quic fake profile when active`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(false)
                .setDesyncHttps(false)
                .setDesyncUdp(true)
                .withUdpFakeBurst(3)
                .setQuicFakeProfile(QuicFakeProfileRealisticInitial)
                .setQuicFakeHost("video.example.test")
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "5")

        assertEquals(QuicFakeProfileRealisticInitial, signature.quicFakeProfile)
        assertEquals("video.example.test", signature.quicFakeHost)
    }

    @Test
    fun `deriveBypassStrategySignature includes fake payload profiles when non-default`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(true)
                .setDesyncHttps(true)
                .setDesyncUdp(true)
                .setHttpFakeProfile(HttpFakeProfileCloudflareGet)
                .setTlsFakeProfile(TlsFakeProfileGoogleChrome)
                .setUdpFakeProfile(UdpFakeProfileDnsQuery)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "9")

        assertEquals(HttpFakeProfileCloudflareGet, signature.httpFakeProfile)
        assertEquals(TlsFakeProfileGoogleChrome, signature.tlsFakeProfile)
        assertEquals(UdpFakeProfileDnsQuery, signature.udpFakeProfile)
        assertNull(signature.fakePayloadSource)
    }

    @Test
    fun `deriveBypassStrategySignature marks command-line raw fake payloads explicitly`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setEnableCmdSettings(true)
                .setCmdArgs("--fake-data :HELLO")
                .setHttpFakeProfile(HttpFakeProfileCloudflareGet)
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "10")

        assertNull(signature.httpFakeProfile)
        assertEquals("custom_raw", signature.fakePayloadSource)
    }

    @Test
    fun `deriveBypassStrategySignature omits quic fake host for compatibility profile`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setDesyncHttp(false)
                .setDesyncHttps(false)
                .setDesyncUdp(true)
                .withUdpFakeBurst(2)
                .setQuicFakeProfile(QuicFakeProfileCompatDefault)
                .setQuicFakeHost("video.example.test")
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "3")

        assertEquals(QuicFakeProfileCompatDefault, signature.quicFakeProfile)
        assertNull(signature.quicFakeHost)
    }

    @Test
    fun `deriveBypassStrategySignature omits quic fake profile in command line mode`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setEnableCmdSettings(true)
                .setDesyncHttp(false)
                .setDesyncHttps(false)
                .setDesyncUdp(true)
                .withUdpFakeBurst(2)
                .setQuicFakeProfile(QuicFakeProfileRealisticInitial)
                .setQuicFakeHost("video.example.test")
                .build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "7")

        assertNull(signature.quicFakeProfile)
        assertNull(signature.quicFakeHost)
    }

    @Test
    fun `deriveBypassStrategySignature includes activation filter ranges`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setGroupActivationFilter(
                    ActivationFilter
                        .newBuilder()
                        .setRound(NumericRange.newBuilder().setStart(2).setEnd(4))
                        .setPayloadSize(NumericRange.newBuilder().setStart(64).setEnd(512))
                        .setStreamBytes(NumericRange.newBuilder().setStart(0).setEnd(2047))
                        .build(),
                ).build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "8")

        assertEquals("2-4", signature.activationRound)
        assertEquals("64-512", signature.activationPayloadSize)
        assertEquals("0-2047", signature.activationStreamBytes)
    }

    @Test
    fun `deriveBypassStrategySignature omits activation filter ranges in command line mode`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .setEnableCmdSettings(true)
                .setGroupActivationFilter(
                    ActivationFilter
                        .newBuilder()
                        .setRound(NumericRange.newBuilder().setStart(2).setEnd(4))
                        .setPayloadSize(NumericRange.newBuilder().setStart(64).setEnd(512))
                        .setStreamBytes(NumericRange.newBuilder().setStart(0).setEnd(2047))
                        .build(),
                ).build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "9")

        assertNull(signature.activationRound)
        assertNull(signature.activationPayloadSize)
        assertNull(signature.activationStreamBytes)
    }

    @Test
    fun `deriveBypassStrategySignature keeps raw adaptive markers and humanized chain summary`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("vpn")
                .addTcpChainSteps(
                    StrategyTcpStep
                        .newBuilder()
                        .setKind("split")
                        .setMarker(AdaptiveMarkerMethod)
                        .build(),
                ).build()

        val signature = deriveBypassStrategySignature(settings = settings, routeGroup = "11")

        assertEquals(AdaptiveMarkerMethod, signature.splitMarker)
        assertEquals("tcp: split(adaptive HTTP method)", signature.chainSummary)
    }
}

private fun appliedRawBaseline() =
    StrategyProbeCandidateSummary(
        id = "baseline_current",
        label = "Current strategy",
        family = "baseline",
        outcome = "success",
        rationale = "typed evidence",
        succeededTargets = 1,
        totalTargets = 1,
        weightedSuccessScore = 1,
        totalWeight = 1,
        qualityScore = 1,
        observationRole = StrategyProbeObservationRole.EPHEMERAL_CANDIDATE_RAW_PATH,
        activeSnapshotFaithful = true,
        runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
        executionEvidenceComplete = true,
        executionAttempts =
            listOf(
                StrategyProbeAttemptExecutionEvidence(
                    probeSucceeded = true,
                    complete = true,
                    responseStage = StrategyProbeResponseStage.RESPONSE_OBSERVED,
                    receipts =
                        listOf(
                            StrategyDesyncExecutionReceipt(
                                connectionOrdinal = 1,
                                disposition = StrategyExecutionDisposition.APPLIED,
                                configuredFamily = StrategyExecutionFamily.SPLIT,
                                effectiveFamily = StrategyExecutionFamily.SPLIT,
                                markerBase = StrategyOffsetMarkerBase.HOST,
                                markerDelta = 1,
                                resolvedOffset = 16,
                                plannedSteps = 1,
                                attemptedActions = 3,
                                completedActions = 3,
                                realWritesCommitted = 2,
                                completedAwaits = 1,
                                payloadBytesCommitted = 32,
                            ),
                        ),
                ),
            ),
    )

private data class VerificationStateCase(
    val reports: Int,
    val successes: Int,
    val runtimeErrors: Int,
    val restarts: Int,
    val expectedState: BypassApproachVerificationState,
)

private fun approachScanSession(
    id: String,
    successful: Boolean,
) = diagnosticsSession(
    id = id,
    profileId = "profile-fast",
    pathMode = ScanPathMode.RAW_PATH.name,
    summary = if (successful) "ok" else "blocked",
    reportJson =
        diagnosticsTestJson().encodeToString(
            EngineScanReportWire.serializer(),
            ScanReport(
                sessionId = id,
                profileId = "profile-fast",
                pathMode = ScanPathMode.RAW_PATH,
                startedAt = 10L,
                finishedAt = 20L,
                summary = if (successful) "ok" else "blocked",
                results =
                    listOf(
                        ProbeResult(
                            probeType = "strategy_http",
                            target = "example.org",
                            outcome = if (successful) "http_ok" else "http_unreachable",
                        ),
                    ),
            ).toEngineScanReportWire(),
        ),
).copy(
    approachProfileId = "profile-fast",
    approachProfileName = "Profile Fast",
)

private fun approachUsageSession(
    totalErrors: Int,
    restartCount: Int,
) = BypassUsageSessionEntity(
    id = "usage",
    startedAt = 30L,
    finishedAt = 40L,
    updatedAt = 40L,
    serviceMode = "VPN",
    approachProfileId = "profile-fast",
    approachProfileName = "Profile Fast",
    strategyId = "",
    strategyLabel = "",
    strategyJson = "",
    networkType = "wifi",
    txBytes = 0L,
    rxBytes = 0L,
    totalErrors = totalErrors.toLong(),
    routeChanges = 0L,
    restartCount = restartCount,
    endedReason = "stopped",
)

private fun AppSettings.Builder.withPrimaryTcpStep(
    kind: TcpChainStepKind,
    marker: String = "host+1",
): AppSettings.Builder {
    val current = build()
    val tlsPreludeSteps = current.effectiveTcpChainSteps().filter { it.kind.isTlsPrelude }
    return setStrategyChains(
        tcpSteps = tlsPreludeSteps + TcpChainStepModel(kind = kind, marker = marker),
        udpSteps = current.effectiveUdpChainSteps(),
    )
}

private fun AppSettings.Builder.withUdpFakeBurst(count: Int): AppSettings.Builder {
    val current = build()
    return setStrategyChains(
        tcpSteps = current.effectiveTcpChainSteps(),
        udpSteps = if (count > 0) listOf(UdpChainStepModel(count = count)) else emptyList(),
    )
}
