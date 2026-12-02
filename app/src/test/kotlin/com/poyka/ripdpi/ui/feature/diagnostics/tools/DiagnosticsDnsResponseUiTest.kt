package com.poyka.ripdpi.ui.feature.diagnostics.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityDomainResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerType
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseOutcome
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseSemantics
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsBoundaryMapper
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFormatter
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsContextGroupUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toProbeResultUiModel
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DiagnosticsDnsResponseUiTest {
    private val app = RuntimeEnvironment.getApplication()
    private val strings = AndroidStringResolver(app)

    @Test
    fun legacyAndMalformedDnsEvidenceRemainExplicitlyMissing() {
        listOf(emptyList(), listOf(ProbeDetail("udpDnsResponse", "{broken}"))).forEach { details ->
            val groups = ProbeResult("dns_integrity", "example.test", "dns_match", details).toDnsResponseGroups(strings)
            assertEquals(2, groups.size)
            groups.forEach { group ->
                assertTrue(group.stackedFields)
                assertEquals(app.getString(R.string.diagnostics_dns_missing), group.fields.first().value)
            }
        }
        assertTrue(ProbeResult("tcp", "example.test", "tcp_ok").toDnsResponseGroups(strings).isEmpty())
    }

    @Test
    fun storedNativeDnsResultProjectsCurrentAndHistoryFactsWithoutRawJson() {
        val response =
            DnsResponseSemantics(
                outcome = DnsResponseOutcome.NXDOMAIN,
                rcode = 3,
                negativeTtlSeconds = 60,
                truncated = false,
                authenticatedData = true,
                hasSoa = true,
                cnameTargets = listOf("alias.example.test"),
                extendedDnsErrorCodes = listOf(15, 16),
            )
        val probe =
            ProbeResult(
                "dns_integrity",
                "example.test",
                "dns_mismatch",
                listOf(
                    ProbeDetail("udpDnsResponse", Json.encodeToString(DnsResponseSemantics.serializer(), response)),
                    ProbeDetail(
                        "encryptedDnsResponse",
                        Json.encodeToString(
                            DnsResponseSemantics.serializer(),
                            response.copy(outcome = DnsResponseOutcome.ANSWER, rcode = 0, negativeTtlSeconds = null),
                        ),
                    ),
                    ProbeDetail("udpServer", "192.0.2.1"),
                ),
            )
        val stored =
            ProbeResultEntity(
                id = "dns-observation",
                sessionId = "scan-1",
                probeType = probe.probeType,
                target = probe.target,
                outcome = probe.outcome,
                detailJson = Json.encodeToString(ListSerializer(ProbeDetail.serializer()), probe.details),
                createdAt = 1_000,
            )
        val restored = DiagnosticsBoundaryMapper(Json).toProbeResult(stored)
        val ui =
            DiagnosticsUiCoreSupport(
                DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()),
                strings,
            ).toProbeResultUiModel(0, ScanPathMode.RAW_PATH, restored)
        val current =
            DiagnosticsUiCoreSupport(DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()), strings)
                .toProbeResultUiModel(0, ScanPathMode.RAW_PATH, probe)
        assertEquals(current.dnsResponses, ui.dnsResponses)
        assertEquals(listOf("udpServer"), ui.details.map { it.label })
        assertEquals(2, ui.dnsResponses.size)
        val udp = ui.dnsResponses.first()
        assertEquals("3", udp.value(R.string.diagnostics_dns_rcode))
        assertEquals("60", udp.value(R.string.diagnostics_dns_negative_ttl))
        assertEquals("15, 16", udp.value(R.string.diagnostics_dns_ede))
        assertEquals(app.getString(R.string.diagnostics_dns_yes), udp.value(R.string.diagnostics_dns_ad))
        assertEquals(app.getString(R.string.diagnostics_dns_unknown), udp.value(R.string.diagnostics_dns_ttl_min))
        assertEquals("0", ui.dnsResponses.last().value(R.string.diagnostics_dns_rcode))
        assertFalse(ui.details.any { it.value.contains("authenticatedData") })
    }

    @Test
    fun edeUnobservedDiffersFromAnObservedReplyWithNoCodes() {
        val answer = DnsResponseSemantics(outcome = DnsResponseOutcome.ANSWER, rcode = 0)
        val unknown = dnsResponseGroup(strings, R.string.diagnostics_dns_source_doh_json, answer)
        val empty =
            dnsResponseGroup(
                strings,
                R.string.diagnostics_dns_source_doh_wire,
                answer.copy(extendedDnsErrorsObserved = true),
            )

        assertEquals(app.getString(R.string.diagnostics_dns_unknown), unknown.value(R.string.diagnostics_dns_ede))
        assertEquals(app.getString(R.string.diagnostics_dns_none), empty.value(R.string.diagnostics_dns_ede))
    }

    @Test
    fun toolShowsSourceEvidenceWithoutTurningLegacyEmptyListsIntoTimeouts() {
        val result =
            DnsIntegrityResult(
                listOf(
                    DnsIntegrityDomainResult(
                        "example.test",
                        DnsIntegrityVerdict.DNS_DISAGREEMENT,
                        emptyList(),
                        emptySet(),
                        emptySet(),
                    ),
                ),
                emptySet(),
                0,
            ).toUiModel(strings)
        val row = result.rows.single()
        assertEquals(app.getString(R.string.diagnostics_dns_disagreement), row.verdict)
        assertEquals(app.getString(R.string.diagnostics_dns_missing), row.udpAnswer)
        assertEquals(3, row.dnsResponses.size)
    }

    @Test
    fun partialComparisonShowsSelectedResolver() {
        val result =
            DnsIntegrityResult(
                listOf(
                    DnsIntegrityDomainResult(
                        domain = "example.test",
                        verdict = DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT,
                        udpRecords = listOf("192.0.2.10"),
                        dohJsonIps = setOf("192.0.2.11"),
                        dohWireIps = emptySet(),
                        dohJsonResolver = "resolver.example",
                    ),
                ),
                emptySet(),
                0,
            ).toUiModel(strings)
        val row = result.rows.single()
        assertEquals(app.getString(R.string.diagnostics_dns_partial_agreement), row.verdict)
        assertEquals(
            "${app.getString(R.string.diagnostics_dns_source_doh_json)} · resolver.example",
            row.dnsResponses[1].title,
        )
    }

    @Test
    fun availabilityKeepsNegativeResponseFactsSeparateFromAddressAvailability() {
        val result =
            listOf(
                DnsServerResult(
                    "Test resolver",
                    DnsServerType.UDP,
                    0,
                    1,
                    null,
                    mapOf("example.test" to DnsResponseSemantics(outcome = DnsResponseOutcome.REFUSED, rcode = 5)),
                ),
            ).toDnsAvailabilityUiModel(strings)
        val row = result.rows.single()
        assertEquals("0/1", row.availability)
        assertEquals(app.getString(R.string.diagnostics_dns_unknown), row.latency)
        assertEquals(app.getString(R.string.dns_mode_plain), row.type)
        assertEquals("5", row.dnsResponses.single().value(R.string.diagnostics_dns_rcode))
        assertTrue(
            row.dnsResponses
                .single()
                .title
                .contains("example.test"),
        )
    }

    @Test
    fun availabilityShowsLatencyWithTheLocalizedUnitAndALabelledDohType() {
        val row =
            listOf(DnsServerResult("Test DoH", DnsServerType.DOH_WIRE, 1, 1, 42L, emptyMap()))
                .toDnsAvailabilityUiModel(strings)
                .rows
                .single()
        assertEquals("DoH", row.type)
        assertEquals("42 ms", row.latency)
    }

    @Test
    fun allOutcomesHaveDistinctLocalizedLabelsAndInvalidFactsAreNotShown() {
        assertEquals(
            DnsResponseOutcome.entries.size,
            DnsResponseOutcome.entries
                .map {
                    app.getString(dnsOutcomeLabel(it))
                }.toSet()
                .size,
        )
        val invalid = dnsResponseGroup(strings, R.string.diagnostics_dns_source_udp, DnsResponseSemantics(rcode = -1))
        assertEquals(app.getString(R.string.diagnostics_dns_missing), invalid.fields.first().value)
    }

    private fun DiagnosticsContextGroupUiModel.value(label: Int): String =
        fields
            .single {
                it.label ==
                    app.getString(label)
            }.value
}
