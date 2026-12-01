package com.poyka.ripdpi.diagnostics.domain

import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.diagnostics.application.planning.ActiveProbeSafetyPolicy
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.ExecutionPolicy
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRedactor
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixProfileId
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixTarget
import com.poyka.ripdpi.serialization.RipDpiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectiveMatrixPlanningTest {
    @Test
    fun `non-manual origins cannot schedule matrix probes`() {
        val policy = ActiveProbeSafetyPolicy()
        val intent = intent()
        assertEquals(intent, policy.enforceTargetBudget(intent, DiagnosticsScanOrigin.USER_INITIATED, true))
        DiagnosticsScanOrigin.entries.filterNot { it == DiagnosticsScanOrigin.USER_INITIATED }.forEach { origin ->
            assertTrue(origin.name, runCatching { policy.enforceTargetBudget(intent, origin, true) }.isFailure)
        }
        assertTrue(
            runCatching {
                policy.enforceTargetBudget(intent, DiagnosticsScanOrigin.USER_INITIATED, false)
            }.isFailure,
        )
    }

    @Test
    fun `profile projection exposes manual target provenance`() {
        val projection = intent().toProfileProjection()
        assertEquals("test-v1", projection.selectiveMatrix?.catalogVersion)
        assertEquals(
            "2026-10-09",
            projection.selectiveMatrix
                ?.targets
                ?.single()
                ?.sourceDate,
        )
        assertTrue(projection.executionPolicy.manualOnly)
    }

    @Test
    fun `redacted session drops the target set hash and keeps pairing labels`() {
        val session =
            ScanSessionEntity(
                id = "session",
                profileId = "selective-availability",
                pathMode = ScanPathMode.RAW_PATH.name,
                serviceMode = null,
                status = "completed",
                summary = "",
                reportJson = null,
                startedAt = 10L,
                finishedAt = 20L,
                networkTransport = "wifi",
                matrixTargetSetRevision = "hash-of-user-hosts",
                matrixProbeRevision = "probe",
                matrixConfigRevision = "config",
            )

        val redacted = requireNotNull(DiagnosticsArchiveRedactor(RipDpiJson).redactSession(session))

        assertNull(redacted.matrixTargetSetRevision)
        assertEquals("wifi", redacted.networkTransport)
        assertEquals("probe" to "config", redacted.matrixProbeRevision to redacted.matrixConfigRevision)
    }

    @Test
    fun `redacted export keeps matrix counts and removes user hosts`() {
        val result =
            EngineProbeResultWire(
                "selective_availability",
                "private-user.example.com",
                "matrix_target_available",
                listOf(
                    ProbeDetail("targetId", "user-1"),
                    ProbeDetail("bodyByteCount", "123"),
                    ProbeDetail("bodyComplete", "true"),
                    ProbeDetail("sourceDate", "2026-10-09"),
                    ProbeDetail("sourceUrl", "https://private-user.example.com/"),
                ),
            )
        val report =
            EngineScanReportWire(
                sessionId = "test",
                profileId = SelectiveMatrixProfileId,
                pathMode = ScanPathMode.RAW_PATH,
                startedAt = 0,
                finishedAt = 1,
                summary = "Matrix",
                results = listOf(result),
            )
        val redacted = requireNotNull(DiagnosticsArchiveRedactor(RipDpiJson).redact(report))
        val encoded = RipDpiJson.encodeToString(EngineScanReportWire.serializer(), redacted)
        assertFalse(encoded.contains("private-user"))
        assertTrue(
            redacted.results
                .single()
                .details
                .contains(ProbeDetail("bodyByteCount", "123")),
        )
        assertTrue(
            redacted.results
                .single()
                .details
                .contains(ProbeDetail("sourceDate", "2026-10-09")),
        )
    }

    private fun intent() =
        DiagnosticsIntent(
            profileId = SelectiveMatrixProfileId,
            displayName = "Matrix",
            settings = defaultDiagnosticsAppSettings(),
            kind = ScanKind.CONNECTIVITY,
            family = DiagnosticProfileFamily.WEB_CONNECTIVITY,
            regionTag = "ru",
            executionPolicy = ExecutionPolicy(true, false, false, ProbePersistencePolicy.MANUAL_ONLY),
            packRefs = emptyList(),
            domainTargets = emptyList(),
            dnsTargets = emptyList(),
            tcpTargets = emptyList(),
            quicTargets = emptyList(),
            serviceTargets = emptyList(),
            circumventionTargets = emptyList(),
            throughputTargets = emptyList(),
            whitelistSni = emptyList(),
            telegramTarget = null,
            strategyProbe = null,
            requestedPathMode = ScanPathMode.RAW_PATH,
            selectiveMatrix =
                SelectiveMatrixConfig(
                    catalogVersion = "test-v1",
                    targets =
                        listOf(
                            SelectiveMatrixTarget(
                                "control",
                                "Control",
                                "https://cloudflare.com/robots.txt",
                                "global",
                                "cloudflare",
                                "https://cloudflare.com",
                                "2026-10-09",
                                targetClass = "cdn",
                                destinationAsn = 13335,
                            ),
                        ),
                ),
        )
}
