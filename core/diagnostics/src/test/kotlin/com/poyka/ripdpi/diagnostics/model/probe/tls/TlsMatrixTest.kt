package com.poyka.ripdpi.diagnostics.model.probe.tls

import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRedactor
import com.poyka.ripdpi.diagnostics.finalization.withoutNetworkScopeAuthority
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsSummaryProjector
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TlsMatrixTest {
    private val config = TlsHopComparisonConfig("2001:db8::1", "control.example", "test.example", "192.0.2.3")
    private val evidence = """{"cells":["OK","TLS_ERROR","OK","TIMEOUT"],"status":"NAME_PATTERN"}"""
    private val local = """{"names":["control.example","test.example"],"addresses":["2001:db8::1","192.0.2.3"]}"""
    private val details = listOf(ProbeDetail(TlsMatrixEvidenceKey, evidence), ProbeDetail(TlsMatrixLocalKey, local))

    @Test
    fun `matrix requires distinct numeric endpoints and valid DNS names`() {
        assertTrue(config.isValid())
        val nat64 = config.copy(host = "64:ff9b::192.0.2.1")
        assertTrue(nat64.isValid())
        assertFalse(nat64.copy(secondIp = "64:ff9b::c000:201").isValid())
        listOf(
            config.copy(secondIp = "2001:0db8:0:0:0:0:0:1"),
            config.copy(secondIp = "::ffff:c000:203"),
            config.copy(secondIp = ""),
            config.copy(host = "endpoint.example"),
            config.copy(secondIp = "endpoint.example"),
            config.copy(testSni = "CONTROL.example"),
            config.copy(testSni = "invalid.example.123"),
        ).forEach { assertFalse(it.toString(), it.isValid()) }
        assertTrue(config.copy(host = "endpoint.example", secondIp = null).isValid())
        assertEquals(listOf(config.host, config.secondIp), parseTlsMatrixLocal(details)?.addresses)
        assertNull(parseTlsMatrixLocal(listOf(ProbeDetail(TlsMatrixLocalKey, local.replace("192.0.2.3", "bad")))))
    }

    @Test
    fun `ordinary export drops addresses and names but retains four ordered cell observations and summary`() {
        val entity =
            ProbeResultEntity(
                "r",
                "s",
                TlsHopComparisonProbeType,
                config.targetId,
                "tls_matrix_name_pattern",
                Json.encodeToString(details),
                1,
            )
        val redacted = DiagnosticsArchiveRedactor(Json).redact(entity)
        listOf(TlsMatrixLocalKey, "control.example", "test.example", "2001:db8::1", "192.0.2.3").forEach {
            assertFalse(redacted.detailJson.contains(it))
        }
        val exported = Json.decodeFromString<List<ProbeDetail>>(redacted.detailJson)
        assertEquals(TlsMatrixStatus.NAME_PATTERN, parseTlsMatrixEvidence(exported)?.status)
        assertEquals(
            listOf(TlsMatrixCell.OK, TlsMatrixCell.TLS_ERROR, TlsMatrixCell.OK, TlsMatrixCell.TIMEOUT),
            parseTlsMatrixEvidence(exported)?.cells,
        )
        val summary = DiagnosticsSummaryProjector().project(null, null, null, null, null, listOf(redacted), emptyList())
        assertTrue(summary.reportMetadata.lines.any { it.contains("tlsMatrix status=NAME_PATTERN") })
    }

    @Test
    fun `unsupported evidence and mismatched patterns fail closed`() {
        listOf(
            evidence.replace("TLS_ERROR", "CERTIFICATE_ERROR"),
            evidence.replace("TLS_ERROR", "CONNECT_ERROR"),
            evidence.replace("TIMEOUT", "NOT_RUN"),
            evidence.replace(",\"TIMEOUT\"", ""),
            evidence.replace("NAME_PATTERN", "ADDRESS_PATTERN"),
            evidence.replace("TLS_ERROR", "unexpected"),
            evidence.replace("{", """{"dns":"test.example","""),
        ).forEach { assertNull(it, canonicalTlsMatrixEvidence(it)) }
        assertNull(parseTlsMatrixEvidence(details + details))
    }

    @Test
    fun `scope change withdraws the matrix verdict but preserves the four observations`() {
        val report =
            EngineScanReportWire(
                sessionId = "s",
                profileId = TlsHopComparisonProfileId,
                pathMode = ScanPathMode.RAW_PATH,
                startedAt = 0,
                finishedAt = 1,
                summary = "Matrix",
                results =
                    listOf(
                        EngineProbeResultWire(
                            TlsHopComparisonProbeType,
                            config.targetId,
                            "tls_matrix_name_pattern",
                            details,
                        ),
                    ),
            )
        val result = report.withoutNetworkScopeAuthority().results.single()
        assertEquals("tls_matrix_inconclusive", result.outcome)
        val parsed = requireNotNull(parseTlsMatrixEvidence(result.details))
        assertEquals(TlsMatrixStatus.INCONCLUSIVE, parsed.status)
        assertEquals(parseTlsMatrixEvidence(details)?.cells, parsed.cells)
    }
}
