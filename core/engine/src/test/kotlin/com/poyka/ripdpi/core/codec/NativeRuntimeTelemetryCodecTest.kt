package com.poyka.ripdpi.core.codec

import com.poyka.ripdpi.core.ProxyForwardingEvidence
import com.poyka.ripdpi.core.runtime.decodeNativeRuntimeSnapshot
import com.poyka.ripdpi.core.runtime.decodeProxyForwardingEvidence
import com.poyka.ripdpi.data.NativeRuntimeTelemetrySchemaVersion
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeRuntimeTelemetryCodecTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `current schema accepts unknown additive fields`() {
        val snapshot =
            json.decodeNativeRuntimeSnapshot(
                """{"source":"proxy","schemaVersion":3,"futureField":true}""",
            )

        assertEquals(NativeRuntimeTelemetrySchemaVersion, snapshot.schemaVersion)
        assertEquals("proxy", snapshot.source)
    }

    @Test
    fun `relay trace fields default when absent and nested future fields are ignored`() {
        val snapshot =
            json.decodeNativeRuntimeSnapshot(
                """
                {
                  "source": "relay",
                  "schemaVersion": 3,
                  "nativeEvents": [{
                    "source": "relay",
                    "level": "info",
                    "message": "runtime ready",
                    "createdAt": 10,
                    "futureEventField": {"nested": true}
                  }],
                  "futureSnapshotField": {"nested": true}
                }
                """.trimIndent(),
            )

        assertEquals(0L, snapshot.nativeEventsDropped)
        assertEquals(
            listOf(null, null, null, null),
            snapshot.nativeEvents.single().let { event ->
                listOf(event.attemptId, event.attemptSequence, event.stage, event.outcome)
            },
        )
    }

    @Test
    fun `learning app scope is optional in the current additive schema`() {
        val snapshots =
            listOf("", " ,\"appScope\":\"e0d09c2c-56cb-4e60-a168-0e069aa6be15\"").map { scope ->
                json.decodeNativeRuntimeSnapshot(
                    """
                    {
                      "source": "proxy",
                      "schemaVersion": 3,
                      "directPathLearningSignals": [{
                        "authority": "shared.example:443",
                        "ipSetDigest": "digest",
                        "event": "QUIC_SUCCESS"$scope
                      }]
                    }
                    """.trimIndent(),
                )
            }

        assertEquals(null, snapshots[0].directPathLearningSignals.single().appScope)
        assertEquals("e0d09c2c-56cb-4e60-a168-0e069aa6be15", snapshots[1].directPathLearningSignals.single().appScope)
    }

    @Test
    fun `missing schema version is rejected`() {
        assertThrows(SerializationException::class.java) {
            json.decodeNativeRuntimeSnapshot("""{"source":"proxy"}""")
        }
    }

    @Test
    fun `non-current schema versions are rejected`() {
        listOf(1, 2, 4).forEach { version ->
            assertThrows(IllegalArgumentException::class.java) {
                json.decodeNativeRuntimeSnapshot(
                    """{"source":"proxy","schemaVersion":$version}""",
                )
            }
        }
    }

    @Test
    fun `proxy forwarding evidence decodes additive privacy-safe counters`() {
        val evidence =
            json.decodeProxyForwardingEvidence(
                """
                {
                  "proxyClientSocketsAccepted": 2,
                  "upstreamSocketCreated": 3,
                  "upstreamOpened": 1,
                  "upstreamOpenFailures": 2,
                  "protectAttempted": 3,
                  "protectSucceeded": 1,
                  "protectRejected": 1,
                  "protectErrors": 1,
                  "upstreamApplicationBytes": 512,
                  "firstUpstreamApplicationForwardedAt": 1000,
                  "lastUpstreamApplicationForwardedAt": 1200,
                  "futureField": true
                }
                """.trimIndent(),
            )

        assertEquals(2L, evidence.proxyClientSocketsAccepted)
        assertEquals(3L, evidence.upstreamSocketCreated)
        assertEquals(1L, evidence.upstreamOpened)
        assertEquals(2L, evidence.upstreamOpenFailures)
        assertEquals(3L, evidence.protectAttempted)
        assertEquals(1L, evidence.protectSucceeded)
        assertEquals(1L, evidence.protectRejected)
        assertEquals(1L, evidence.protectErrors)
        assertEquals(512L, evidence.upstreamApplicationBytes)
        assertEquals(1000L, evidence.firstUpstreamApplicationForwardedAt)
        assertEquals(1200L, evidence.lastUpstreamApplicationForwardedAt)
    }

    @Test
    fun `missing proxy forwarding evidence fields default to zero`() {
        assertEquals(ProxyForwardingEvidence.Empty, json.decodeProxyForwardingEvidence("{}"))
    }
}
