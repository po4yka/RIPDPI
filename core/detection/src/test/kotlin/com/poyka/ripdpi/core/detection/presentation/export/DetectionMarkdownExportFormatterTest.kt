package com.poyka.ripdpi.core.detection.presentation.export

import com.poyka.ripdpi.core.detection.CheckExecutionStatus
import com.poyka.ripdpi.core.detection.DetectionScope
import com.poyka.ripdpi.core.detection.EvidenceConfidence
import com.poyka.ripdpi.core.detection.EvidenceItem
import com.poyka.ripdpi.core.detection.EvidenceSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionMarkdownExportFormatterTest {
    @Test
    fun `partial positive evidence keeps its execution status`() {
        val fixture = detectionExportFixture()
        val output =
            DetectionMarkdownExportFormatter.format(
                result =
                    fixture.copy(
                        geoIp =
                            fixture.geoIp.copy(
                                detected = true,
                                executionStatus = CheckExecutionStatus.INCONCLUSIVE,
                            ),
                    ),
                metadata = exportMetadata(),
            )

        assertTrue(output.contains("## GeoIp\n\n- status: [DETECTED]\n- execution: INCONCLUSIVE"))
    }

    @Test
    fun `inconclusive checks and unrun sections are explicit`() {
        val fixture = detectionExportFixture()
        val output =
            DetectionMarkdownExportFormatter.format(
                result =
                    fixture.copy(
                        geoIp =
                            fixture.geoIp.copy(
                                detected = false,
                                needsReview = false,
                                findings = emptyList(),
                                evidence = emptyList(),
                                executionStatus = CheckExecutionStatus.INCONCLUSIVE,
                            ),
                        ipComparison = null,
                    ),
                metadata = exportMetadata(),
            )

        assertTrue(output.contains("## GeoIp\n\n- status: [INCONCLUSIVE]"))
        assertTrue(output.contains("| IpComparison | [NOT RUN] |"))
    }

    @Test
    fun `output contains summary code block`() {
        val output =
            DetectionMarkdownExportFormatter.format(
                result = detectionExportFixture(),
                metadata = exportMetadata(),
            )

        assertTrue(output.contains("```\nVERDICT: "))
        assertTrue(output.contains("EXPOSURE: "))
        assertTrue(output.contains("PRIVACY MODE: false"))
        assertTrue(output.contains("TIMESTAMP: 2026-05-10T10:15:30Z"))
    }

    @Test
    fun `output contains all required section headers`() {
        val output =
            DetectionMarkdownExportFormatter.format(
                result = detectionExportFixture(),
                metadata = exportMetadata(),
            )

        listOf(
            "## Verdict",
            "## Section Summary",
            "## GeoIp",
            "## IpComparison",
            "## CdnPulling",
            "## DirectSigns",
            "## IndirectSigns",
            "## NativeSigns",
            "## IcmpSpoofing",
            "## RttTriangulation",
            "## LocationSignals",
            "## IpChannels",
            "## TunProbeDiagnostics",
            "## Bypass",
        ).forEach { header ->
            assertTrue("missing $header", output.contains(header))
        }
    }

    @Test
    fun `xray uuid is exported as a presence flag`() {
        val output =
            DetectionMarkdownExportFormatter.format(
                result = detectionExportFixture(),
                metadata = exportMetadata(),
            )

        assertTrue(output.contains("uuidPresent: true"))
        assertFalse(output.contains("uuid: "))
    }

    @Test
    fun `privacy mode masks ips in markdown output`() {
        val output =
            DetectionMarkdownExportFormatter.format(
                result = detectionExportFixture(),
                metadata = exportMetadata(privacyMode = true),
            )

        assertFalse(output.contains(FixturePublicIp))
        assertTrue(output.contains("5.6.*.*"))
        assertTrue(output.contains("127.0.0.1"))
    }

    @Test
    fun `output contains scoped verdict provenance and evidence scopes`() {
        val fixture = detectionExportFixture()
        val result =
            fixture.copy(
                directSigns =
                    fixture.directSigns.copy(
                        evidence =
                            listOf(
                                EvidenceItem(
                                    source = EvidenceSource.INSTALLED_APP,
                                    detected = true,
                                    confidence = EvidenceConfidence.MEDIUM,
                                    description = "Targeted bypass app installed",
                                ),
                            ),
                    ),
                ipComparison =
                    fixture.ipComparison?.copy(
                        category =
                            fixture.ipComparison.category.copy(
                                evidence =
                                    listOf(
                                        EvidenceItem(
                                            source = EvidenceSource.IP_COMPARISON,
                                            detected = true,
                                            confidence = EvidenceConfidence.HIGH,
                                            description = "Regional paths report different public IPs",
                                        ),
                                    ),
                            ),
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

        val output = DetectionMarkdownExportFormatter.format(result, exportMetadata())

        assertTrue(
            output,
            listOf(
                "- appliedRule: R1",
                "- appliedScopes: LOCAL_INVENTORY, NETWORK_OBSERVATION",
                "- uniqueSignalCount: 2",
                "  - [LOCAL_INVENTORY] Targeted bypass app installed",
                "  - [NETWORK_OBSERVATION] Regional paths report different public IPs",
            ).all(output::contains),
        )
    }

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

        val masked = DetectionMarkdownExportFormatter.format(result, exportMetadata(privacyMode = true))
        val plain = DetectionMarkdownExportFormatter.format(result, exportMetadata(privacyMode = false))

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
