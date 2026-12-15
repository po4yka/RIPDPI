package com.poyka.ripdpi.service.check.nodecheck

import com.google.crypto.tink.subtle.Ed25519Verify
import com.poyka.ripdpi.service.telemetry.fieldreport.ClientFieldReportSchema
import com.poyka.ripdpi.service.telemetry.fieldreport.contractFile
import com.poyka.ripdpi.service.telemetry.fieldreport.contractJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import java.time.Instant
import java.util.Base64

class NodeAddressCheckAttestationTest {
    private val schema = ClientFieldReportSchema(contractJson("node-address-check.schema.json"))
    private val signer = SeedNodeCheckSigner(ByteArray(32) { 1 })
    private val passed =
        NodeProbeOutcome(
            NodeProbeStatus.Pass,
            NodeProbeStatus.Pass,
            NodeProbeStatus.Pass,
            NodeIcmpHint.NoReply,
            BulkTransfer(65_536, 65_536, BulkEnd.Complete, exact = true),
        )
    private val check =
        NodeAddressCheck("192.0.2.10", 443, Instant.parse("2026-11-27T09:00:00Z"), NodeNetworkType.Cellular, passed)

    private fun verifies(document: JsonObject): Boolean {
        val signature = document.getValue("signature").jsonObject
        val record = JsonObject(document - "signature")
        return try {
            Ed25519Verify(Base64.getDecoder().decode(signature.getValue("public_key").jsonPrimitive.content))
                .verify(
                    Base64.getDecoder().decode(signature.getValue("value").jsonPrimitive.content),
                    canonicalJson(record).toByteArray(Charsets.UTF_8),
                )
            true
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    @Test
    fun `signed context binds the measured server name and the original record`() {
        val document = Json.parseToJsonElement(check.attestWithServerName(signer, "example.org")).jsonObject
        assertEquals(check.record(), document.getValue("measurement").jsonObject)
        assertEquals("example.org", document.getValue("server_name").jsonPrimitive.content)
        assertEquals(true, verifies(document))
        val changed = JsonObject(document + ("server_name" to kotlinx.serialization.json.JsonPrimitive("example.net")))
        assertEquals(false, verifies(changed))
    }

    @Test
    fun `the signed canonical record and attestation equal the vendored golden`() {
        val golden = Json.parseToJsonElement(contractFile("node-address-check.golden.json").readText()).jsonObject

        assertEquals(
            """{"address":"192.0.2.10","checked_at":"2026-11-27T09:00:00Z","port":443,""" +
                """"probes":{"bulk":"pass","icmp":"no_reply","tcp":"pass","tls":"pass"},"schema_version":2,""" +
                """"vantage":{"network_type":"cellular","side":"filtered"}}""",
            canonicalJson(check.record()),
        )
        assertEquals(golden, Json.parseToJsonElement(check.attest(signer)).jsonObject)
        assertEquals(emptyList<String>(), schema.errors(golden))
    }

    @Test
    fun `every produced document validates against the vendored schema`() {
        val outcomes =
            listOf(
                passed,
                NodeProbeOutcome(
                    NodeProbeStatus.Pass,
                    NodeProbeStatus.Pass,
                    NodeProbeStatus.Fail,
                    NodeIcmpHint.Reply,
                    null,
                ),
                NodeProbeOutcome(
                    NodeProbeStatus.Pass,
                    NodeProbeStatus.Fail,
                    NodeProbeStatus.NotRun,
                    NodeIcmpHint.NotRun,
                    null,
                ),
                NodeProbeOutcome(
                    NodeProbeStatus.Fail,
                    NodeProbeStatus.NotRun,
                    NodeProbeStatus.NotRun,
                    NodeIcmpHint.NoReply,
                    null,
                ),
            )
        for (outcome in outcomes) {
            for (type in NodeNetworkType.entries) {
                val document =
                    Json
                        .parseToJsonElement(
                            check.copy(outcome = outcome, networkType = type).attest(signer),
                        ).jsonObject
                assertEquals(emptyList<String>(), schema.errors(document))
                assertEquals(true, verifies(document))
            }
        }
        val ipv6 = check.copy(address = "2001:db8::1", checkedAt = Instant.parse("2026-11-27T09:00:00.987Z"))
        val document = Json.parseToJsonElement(ipv6.attest(signer)).jsonObject
        assertEquals(emptyList<String>(), schema.errors(document))
        assertEquals("2026-11-27T09:00:00Z", document.getValue("checked_at").jsonPrimitive.content)
    }

    @Test
    fun `a tampered record fails verification`() {
        val document = Json.parseToJsonElement(check.attest(signer)).jsonObject
        assertEquals(true, verifies(document))

        val probes = document.getValue("probes").jsonObject
        val bulkFlipped = JsonObject(document + ("probes" to JsonObject(probes + ("bulk" to JsonPrimitive("fail")))))
        val portChanged = JsonObject(document + ("port" to JsonPrimitive(444)))
        val addressChanged = JsonObject(document + ("address" to JsonPrimitive("192.0.2.11")))

        assertEquals(false, verifies(bulkFlipped))
        assertEquals(false, verifies(portChanged))
        assertEquals(false, verifies(addressChanged))
    }

    @Test
    fun `the schema validator rejects an extra member`() {
        val golden = contractJson("node-address-check.golden.json")
        assertEquals(true, schema.errors(JsonObject(golden + ("device" to JsonPrimitive("x")))).isNotEmpty())
    }

    @Test
    fun `tls and bulk cannot run after a stage that did not pass`() {
        assertThrows(IllegalArgumentException::class.java) {
            NodeProbeOutcome(
                NodeProbeStatus.Fail,
                NodeProbeStatus.Pass,
                NodeProbeStatus.NotRun,
                NodeIcmpHint.NoReply,
                null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            NodeProbeOutcome(
                NodeProbeStatus.Pass,
                NodeProbeStatus.Fail,
                NodeProbeStatus.Pass,
                NodeIcmpHint.NoReply,
                null,
            )
        }
    }

    @Test
    fun `addresses are accepted only as ip literals in the bundle form`() {
        assertEquals("192.0.2.10", canonicalNodeAddress(" 192.0.2.10 "))
        assertEquals("2001:db8::1", canonicalNodeAddress("2001:0DB8:0:0:0:0:0:1"))
        assertEquals("::1", canonicalNodeAddress("0:0:0:0:0:0:0:1"))
        assertEquals("2001:db8:0:1:1:1:1:1", canonicalNodeAddress("2001:db8:0:1:1:1:1:1"))
        assertEquals("1::", canonicalNodeAddress("1:0:0:0:0:0:0:0"))
        assertNull(canonicalNodeAddress("example.com"))
        assertNull(canonicalNodeAddress("256.1.1.1"))
        assertNull(canonicalNodeAddress("1.2.3"))
        assertNull(canonicalNodeAddress("::ffff:192.0.2.1"))
        assertNull(canonicalNodeAddress("2001:db8::zz"))
    }

    @Test
    fun `a server name is a dns host name that the certificate can be checked against`() {
        assertEquals("node.example.org", canonicalNodeServerName(" Node.Example.ORG. "))
        assertEquals("a-1.b2.example", canonicalNodeServerName("a-1.b2.example"))
        assertNull(canonicalNodeServerName(""))
        assertNull(canonicalNodeServerName("localhost"))
        assertNull(canonicalNodeServerName("192.0.2.10"))
        assertNull(canonicalNodeServerName("2001:db8::1"))
        assertNull(canonicalNodeServerName("-bad.example.org"))
        assertNull(canonicalNodeServerName("bad-.example.org"))
        assertNull(canonicalNodeServerName("a..example.org"))
        assertNull(canonicalNodeServerName("node example.org"))
        assertNull(canonicalNodeServerName("${"a".repeat(64)}.example.org"))
    }
}
