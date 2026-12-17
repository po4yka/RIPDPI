package com.poyka.ripdpi.subscription.selector.probe

import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.profile.quality.ProfileQualityReason
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.service.runtime.activation.CandidateRelayProbeEnvironment
import com.poyka.ripdpi.service.runtime.activation.ProfileUtilityProbeFixtures
import com.poyka.ripdpi.service.runtime.activation.reachableCandidateHttpProbe
import com.poyka.ripdpi.service.telemetry.fieldreport.FieldReportLedger
import com.poyka.ripdpi.service.telemetry.fieldreport.FieldReportNetwork
import com.poyka.ripdpi.subscription.selector.MemberProbeResult
import com.poyka.ripdpi.subscription.selector.MemberProbeTarget
import com.poyka.ripdpi.subscription.selector.TestPhysicalNetworkEvidence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelayPayloadMemberLatencyProbeTest {
    @Test
    fun `REALITY TCP without Vision measures its native relay route`() =
        runTest {
            val url = "https://probe.example/payload"
            val probes =
                ProfileUtilityProbeFixtures(
                    reachableCandidateHttpProbe(url),
                    { CandidateRelayProbeEnvironment(false, "chrome_stable", emptyMap(), false, false) },
                    { false },
                    {},
                )
            val member =
                ProxyProfile.VlessReality(
                    "node",
                    "Node",
                    "group",
                    "edge.example",
                    443,
                    "user",
                    "A".repeat(43),
                    "",
                    "edge.example",
                    flow = "",
                )

            val result =
                withContext(Dispatchers.IO) {
                    RelayPayloadMemberLatencyProbe(probes.relay, noConsentFieldReports(), clock = SystemAppClock)
                        .measure(member, MemberProbeTarget.Reachability(url))
                }

            assertEquals(MemberProbeResult(0L, reason = ProfileQualityReason.Verified), result)

            // A failing field-report count leaves the probe result intact.
            var networkRead = false
            val failingCount =
                FieldReportLedger(
                    File.createTempFile("field-report", ".json").apply { delete() },
                    { true },
                    { 0L },
                    {
                        networkRead = true
                        error("network context unavailable")
                    },
                    TestPhysicalNetworkEvidence()::capture,
                )
            val counted =
                withContext(Dispatchers.IO) {
                    RelayPayloadMemberLatencyProbe(probes.relay, failingCount, clock = SystemAppClock)
                        .measure(member, MemberProbeTarget.Reachability(url))
                }
            assertEquals(MemberProbeResult(0L, reason = ProfileQualityReason.Verified), counted)
            assertFalse(networkRead)

            val participating =
                withContext(Dispatchers.IO) {
                    RelayPayloadMemberLatencyProbe(probes.relay, failingCount, clock = SystemAppClock)
                        .measure(member, MemberProbeTarget.Reachability(url, member.groupId))
                }
            assertEquals(MemberProbeResult(0L, reason = ProfileQualityReason.Verified), participating)
            assertTrue(networkRead)
        }

    @Test
    fun `a probe on stable wifi records the wifi bucket`() =
        runTest {
            assertFieldReport(emptyList(), counted = true)
        }

    @Test
    fun `switching from wifi to LTE during a probe discards the report`() =
        runTest {
            assertFieldReport(listOf("cellular"), counted = false)
        }

    @Test
    fun `returning to wifi during a probe also discards the report`() =
        runTest {
            assertFieldReport(listOf("cellular", "wifi"), counted = false)
        }

    private suspend fun assertFieldReport(
        handover: List<String>,
        counted: Boolean,
    ) {
        val url = "https://probe.example/payload"
        val file = File.createTempFile("field-report", ".json").apply { delete() }
        var transport = "wifi"
        val order = mutableListOf<String>()
        val physical = TestPhysicalNetworkEvidence().apply { handover("wifi") }
        val ledger =
            FieldReportLedger(file, { true }, { 0L }, {
                order += "capture"
                FieldReportNetwork("none", transport)
            }, physical::capture)
        val probes =
            ProfileUtilityProbeFixtures(
                reachableCandidateHttpProbe(url),
                { CandidateRelayProbeEnvironment(false, "chrome_stable", emptyMap(), false, false) },
                { false },
                {
                    order += "probe"
                    handover.forEach {
                        transport = it
                        physical.handover(it)
                    }
                },
            )
        val member =
            ProxyProfile.VlessReality(
                "node",
                "node",
                "group",
                "edge.example",
                443,
                "user",
                "A".repeat(43),
                "",
                "edge.example",
                flow = "",
            )
        try {
            val result =
                withContext(Dispatchers.IO) {
                    RelayPayloadMemberLatencyProbe(probes.relay, ledger, clock = SystemAppClock)
                        .measure(member, MemberProbeTarget.Reachability(url, member.groupId))
                }

            assertEquals(MemberProbeResult(0L, reason = ProfileQualityReason.Verified), result)
            assertEquals(counted, file.exists())
            if (counted) assertTrue(file.readText().contains("\"networkType\":\"wifi\""))
            assertEquals(listOf("capture", "probe"), order)
        } finally {
            file.delete()
        }
    }
}

private fun noConsentFieldReports(): FieldReportLedger =
    FieldReportLedger(
        File.createTempFile("field-report", ".json").apply { delete() },
        { false },
        { 0L },
        { FieldReportNetwork("none", "other") },
        { null },
    )
