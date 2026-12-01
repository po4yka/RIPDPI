package com.poyka.ripdpi.core.detection.presentation.export

import com.poyka.ripdpi.core.detection.CheckExecutionStatus
import com.poyka.ripdpi.core.detection.DetectionScope
import com.poyka.ripdpi.core.detection.EvidenceConfidence
import com.poyka.ripdpi.core.detection.EvidenceItem
import com.poyka.ripdpi.core.detection.EvidenceSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionJsonExportFormatterTest {
    @Test
    fun `execution state distinguishes errors observations and unrun categories`() {
        val fixture = detectionExportFixture()
        val result =
            fixture.copy(
                geoIp = fixture.geoIp.copy(executionStatus = CheckExecutionStatus.ERROR),
                dnsLeak = fixture.geoIp.copy(executionStatus = CheckExecutionStatus.OBSERVATION_ONLY),
                ipComparison = null,
            )

        val results =
            parseJson(
                DetectionJsonExportFormatter.format(result, exportMetadata()),
            ).getValue("results").jsonObject

        assertEquals(
            "ERROR",
            results
                .getValue("geoIp")
                .jsonObject
                .getValue("executionStatus")
                .jsonPrimitive.content,
        )
        assertEquals(
            "true",
            results
                .getValue("geoIp")
                .jsonObject
                .getValue("hasError")
                .jsonPrimitive.content,
        )
        assertEquals(
            "OBSERVATION_ONLY",
            results
                .getValue("dnsLeak")
                .jsonObject
                .getValue("executionStatus")
                .jsonPrimitive.content,
        )
        assertEquals(
            "false",
            results
                .getValue("dnsLeak")
                .jsonObject
                .getValue("hasError")
                .jsonPrimitive.content,
        )
        assertEquals(
            "NOT_RUN",
            results
                .getValue("ipComparison")
                .jsonObject
                .getValue("executionStatus")
                .jsonPrimitive.content,
        )
        assertEquals(
            "false",
            results
                .getValue("ipComparison")
                .jsonObject
                .getValue("hasError")
                .jsonPrimitive.content,
        )
    }

    @Test
    fun `json contains required top level keys`() {
        val root = parseJson(DetectionJsonExportFormatter.format(detectionExportFixture(), exportMetadata()))

        assertNotNull(root["meta"])
        assertNotNull(root["verdict"])
        assertNotNull(root["results"])
        assertNotNull(root["ipConsensus"])
    }

    @Test
    fun `format version is 1`() {
        val root = parseJson(DetectionJsonExportFormatter.format(detectionExportFixture(), exportMetadata()))

        assertEquals(
            "2",
            root
                .getValue("meta")
                .jsonObject
                .getValue("formatVersion")
                .jsonPrimitive.content,
        )
    }

    @Test
    fun `xray credentials are exported as presence flags`() {
        val output = DetectionJsonExportFormatter.format(detectionExportFixture(), exportMetadata())

        assertTrue(output.contains("\"publicKeyPresent\": true"))
        assertTrue(output.contains("\"uuidPresent\": true"))
        assertFalse(output.contains("\"publicKey\":"))
        assertFalse(output.contains("\"uuid\":"))
    }

    @Test
    fun `privacy mode masks ips in json string fields`() {
        val output =
            DetectionJsonExportFormatter.format(
                result = detectionExportFixture(),
                metadata = exportMetadata(privacyMode = true),
            )

        assertFalse(output.contains(FixturePublicIp))
        assertTrue(output.contains("5.6.*.*"))
        assertTrue(output.contains("127.0.0.1"))
    }

    @Test
    fun `json includes scoped verdict provenance and evidence scopes`() {
        val fixture = detectionExportFixture()
        val inventoryEvidence =
            EvidenceItem(
                source = EvidenceSource.INSTALLED_APP,
                detected = true,
                confidence = EvidenceConfidence.MEDIUM,
                description = "Targeted bypass app installed",
                family = "xray",
                packageName = "com.example.targeted",
            )
        val networkEvidence =
            EvidenceItem(
                source = EvidenceSource.IP_COMPARISON,
                detected = true,
                confidence = EvidenceConfidence.HIGH,
                description = "Regional paths report different public IPs",
            )
        val result =
            fixture.copy(
                directSigns = fixture.directSigns.copy(evidence = listOf(inventoryEvidence)),
                ipComparison =
                    fixture.ipComparison?.copy(
                        category = fixture.ipComparison.category.copy(evidence = listOf(networkEvidence)),
                    ),
                verdictExplanation =
                    fixture.verdictExplanation?.copy(
                        appliedScopes =
                            listOf(
                                DetectionScope.LOCAL_INVENTORY,
                                DetectionScope.NETWORK_OBSERVATION,
                            ),
                        uniqueSignalCount = 2,
                    ),
            )

        val root = parseJson(DetectionJsonExportFormatter.format(result, exportMetadata()))
        val verdict = root.getValue("verdict").jsonObject
        val results = root.getValue("results").jsonObject
        val directEvidence =
            results
                .getValue("directSigns")
                .jsonObject
                .getValue("evidence")
                .jsonArray
                .single()
                .jsonObject
        val networkEvidenceJson =
            results
                .getValue("ipComparison")
                .jsonObject
                .getValue("evidence")
                .jsonArray
                .single()
                .jsonObject

        assertEquals(
            listOf("LOCAL_INVENTORY,NETWORK_OBSERVATION", "2", "LOCAL_INVENTORY", "NETWORK_OBSERVATION"),
            listOf(
                verdict
                    .getValue("appliedScopes")
                    .jsonArray
                    .joinToString(",") { it.jsonPrimitive.content },
                verdict.getValue("uniqueSignalCount").jsonPrimitive.content,
                directEvidence.getValue("scope").jsonPrimitive.content,
                networkEvidenceJson.getValue("scope").jsonPrimitive.content,
            ),
        )
    }

    private fun parseJson(output: String) = Json.parseToJsonElement(output).jsonObject

    @Test
    fun `privacy mode hides xray outbound server names sni and tags`() {
        val fixture = detectionExportFixture()
        val scan = fixture.bypassResult.xrayApiScanResult!!
        val outbound =
            scan.outbounds.single().copy(tag = "private-relay-tag", address = "vpn.example.org", sni = "private-sni")
        val result =
            fixture.copy(
                bypassResult =
                    fixture.bypassResult.copy(
                        xrayApiScanResult = scan.copy(outbounds = listOf(outbound)),
                    ),
                verdictNarrative = null,
            )

        val masked = DetectionJsonExportFormatter.format(result, exportMetadata(privacyMode = true))
        val plain = DetectionJsonExportFormatter.format(result, exportMetadata(privacyMode = false))

        listOf("vpn.example.org", "private-sni", "private-relay-tag").forEach { name ->
            assertFalse(name, masked.contains(name))
            assertTrue(name, plain.contains(name))
        }
    }

    private fun exportMetadata(privacyMode: Boolean = false): DetectionExportMetadata =
        DetectionExportMetadata(
            timestamp = "2026-05-10T10:15:30Z",
            appVersion = "0.0.7-test",
            buildType = "debug",
            privacyMode = privacyMode,
        )
}
