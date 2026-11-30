package com.poyka.ripdpi.service.telemetry.fieldreport

import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.diagnostics.FieldFailureStage
import com.poyka.ripdpi.data.diagnostics.FieldStall
import com.poyka.ripdpi.data.diagnostics.FieldStallBytesBucket
import com.poyka.ripdpi.data.diagnostics.FieldStallDirection
import com.poyka.ripdpi.data.diagnostics.FieldStallEndMode
import com.poyka.ripdpi.serialization.RipDpiJson
import com.poyka.ripdpi.service.relay.health.CandidateMeasurementStage
import com.poyka.ripdpi.service.relay.health.CandidateRelayMeasurement
import com.poyka.ripdpi.service.session.config.CandidateConfigurationProofs
import com.poyka.ripdpi.service.testsupport.sampleResolvedRelayConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

class FieldReportTest {
    private val schema = ClientFieldReportSchema()
    private val hintSchema = ClientFieldReportSchema(contractJson("client-network-hint.schema.json"))
    private val network = FieldReportNetwork("server_hint", "cellular", asn = 64500, country = "ZZ")
    private val simOperator = FieldReportNetwork("sim", "cellular", mcc = "001", mnc = "01")
    private val member = FieldReportMember("group", "member")
    private val reality = "p0-reality-upcloud-prod"
    private val hysteria = "p2-hysteria2-upcloud-prod"

    @Test
    fun `validator accepts the vendored goldens and rejects every vendored negative report and hint`() {
        assertEquals(emptyList<String>(), schema.errors(contractJson("client-field-report.golden.json")))
        assertEquals(emptyList<String>(), schema.errors(contractJson("client-field-report.golden-sim.json")))
        assertEquals(emptyList<String>(), hintSchema.errors(contractJson("client-network-hint.golden.json")))
        val reports = negatives("report-")
        assertTrue(reports.size >= 34)
        reports.forEach { name -> assertTrue(name, schema.errors(contractJson("negative/$name")).isNotEmpty()) }
        val hints = negatives("hint-")
        assertTrue(hints.size >= 6)
        hints.forEach { name -> assertTrue(name, hintSchema.errors(contractJson("negative/$name")).isNotEmpty()) }
    }

    @Test
    fun `the hint parser accepts the vendored golden and discards every vendored negative hint`() {
        assertEquals(
            NetworkHint(64500, "ZZ", 21_600, epoch("2026-11-19T16:00:00Z")),
            parseNetworkHint(contractFile("client-network-hint.golden.json").readText(), epoch("2026-11-19T10:30:00Z")),
        )
        negatives("hint-").forEach { name ->
            assertNull(name, parseNetworkHint(contractFile("negative/$name").readText(), epoch("2026-11-19T10:30:00Z")))
        }
        assertNull(parseNetworkHint("not json", 0))
    }

    @Test
    fun `a hint observed in the future expires one ttl after it was received`() {
        // The golden says 10:00; the device clock reads 06:00, so the server clock is ahead.
        val received = epoch("2026-11-19T06:00:00Z")

        assertEquals(
            epoch("2026-11-19T12:00:00Z"),
            parseNetworkHint(contractFile("client-network-hint.golden.json").readText(), received)?.expiresAtMillis,
        )
    }

    @Test
    fun `a sim operator hour builds the vendored sim golden and validates`() {
        val report = requireNotNull(buildFieldReport(goldenHour(simOperator), "1.4", setOf(reality, hysteria)))

        assertEquals(emptyList<String>(), schema.errors(report))
        assertEquals(oneHourWindow(contractJson("client-field-report.golden-sim.json")), report)
    }

    @Test
    fun `an operator code splits into mcc and mnc with leading zeros kept`() {
        assertEquals(FieldReportNetwork("sim", "cellular", mcc = "250", mnc = "01"), simNetwork("25001"))
        assertEquals(FieldReportNetwork("sim", "cellular", mcc = "310", mnc = "260"), simNetwork("310260"))
        listOf(null, "", "2500", "2500123", "25a01").forEach { assertNull(it, simNetwork(it)) }
    }

    @Test
    fun `a network that breaks the source rules builds no report`() {
        listOf(
            simOperator.copy(networkType = "wifi"),
            simOperator.copy(asn = 64500),
            simOperator.copy(mnc = "0001"),
            network.copy(asn = null),
            network.copy(mcc = "001", mnc = "01"),
            FieldReportNetwork("none", "wifi", asn = 64500),
            FieldReportNetwork("none", "wifi", mcc = "001", mnc = "01"),
            FieldReportNetwork("lookup", "wifi"),
        ).forEach { invalid ->
            assertNull(invalid.toString(), buildFieldReport(goldenHour(invalid), "1.4", setOf(reality, hysteria)))
        }
        // An hour stored before the network was recorded is never sent.
        assertNull(buildFieldReport(goldenHour(network).copy(network = null), "1.4", setOf(reality, hysteria)))
        // No identity is still a report.
        val none =
            requireNotNull(buildFieldReport(goldenHour(FieldReportNetwork("none", "wifi")), "1.4", setOf(reality)))
        assertEquals(emptyList<String>(), schema.errors(none))
    }

    @Test
    fun `an hour of attempts builds the vendored golden buckets and validates`() {
        val hour = goldenHour(network, withStall = true)
        assertEquals(epoch("2026-11-19T10:00:00Z"), hour.startEpochMillis)
        val report = requireNotNull(buildFieldReport(hour, "1.4", setOf(reality, hysteria)))

        assertEquals(emptyList<String>(), schema.errors(report))
        assertEquals(oneHourWindow(contractJson("client-field-report.golden.json")), report)
    }

    @Test
    fun `attempts on another network go to a separate hour`() {
        val at = epoch("2026-11-19T10:15:00Z")
        val state =
            FieldReportState()
                .record(FieldReportAttempt(reality, "xhttp", null, 10, member), network, at)
                .record(FieldReportAttempt(reality, "xhttp", null, 10, member), simOperator, at)
                .record(FieldReportAttempt(reality, "xhttp", null, 10, member), network, at)

        assertEquals(listOf(network, simOperator), state.hours.map { it.network })
        assertEquals(listOf(2L, 1L), state.hours.map { it.buckets.single().attempts })
    }

    /** The vendored golden buckets, recorded on [measuredOn], plus a suppressed and a foreign bucket. */
    private fun goldenHour(
        measuredOn: FieldReportNetwork,
        withStall: Boolean = false,
    ): FieldReportHour {
        // Each latency is an inclusive slot bound, so the slot counts below are the golden histograms.
        val slotLatencies = longArrayOf(50, 100, 250, 500, 1_000, 2_500, 5_000, 5_001)
        var state = FieldReportState()
        val lastMilli = epoch("2026-11-19T10:59:59.999Z")

        fun add(
            serverRef: String,
            protocol: String,
            stage: FieldFailureStage?,
            slots: List<Int>,
            stall: FieldStall? = null,
        ) = slots.forEachIndexed { slot, count ->
            repeat(count) {
                state =
                    state.record(
                        FieldReportAttempt(serverRef, protocol, stage, slotLatencies[slot], member, stall),
                        measuredOn,
                        lastMilli,
                    )
            }
        }
        add(reality, "vless-reality", null, listOf(0, 3, 18, 12, 6, 2, 1, 0))
        add(reality, "vless-reality", FieldFailureStage.TlsHandshake, listOf(0, 0, 0, 0, 1, 2, 1, 3))
        add(hysteria, "hysteria2", FieldFailureStage.QuicHandshake, listOf(0, 0, 0, 0, 0, 0, 0, 5))
        if (withStall) {
            add(
                reality,
                "vless-reality",
                FieldFailureStage.PostHandshakeStall,
                listOf(0, 0, 2, 4, 3, 0, 0, 0),
                silentStall,
            )
        }
        // Suppressed: four attempts. Filtered: an endpoint the target group does not own.
        add(hysteria, "hysteria2", FieldFailureStage.TcpReset, listOf(4, 0, 0, 0, 0, 0, 0, 0))
        add("other-subscription-node", "hysteria2", null, listOf(9, 0, 0, 0, 0, 0, 0, 0))
        return state.hours.single()
    }

    /** The vendored goldens cover a six-hour window; a client report always covers one hour. */
    private fun oneHourWindow(golden: JsonObject): JsonObject =
        JsonObject(
            golden +
                (
                    "window" to
                        JsonObject(
                            golden.getValue("window").jsonObject + ("duration_hours" to JsonPrimitive(1)),
                        )
                ) +
                (
                    "buckets" to
                        JsonArray(
                            golden
                                .getValue("buckets")
                                .jsonArray
                                .sortedByDescending {
                                    it.jsonObject
                                        .getValue(
                                            "attempts",
                                        ).jsonPrimitive.content
                                        .toInt()
                                },
                        )
                ),
        )

    private fun negatives(prefix: String): List<String> =
        contractFile("negative")
            .listFiles { file -> file.name.startsWith(prefix) && file.name.endsWith(".json") }
            .orEmpty()
            .map { it.name }
            .sorted()

    @Test
    fun `report holds only allow-listed values of the probe input`() {
        val profile =
            ProxyProfile.VlessReality(
                id = "member-id-7f3a",
                displayName = reality,
                groupId = "group-id-91c2",
                server = "198.51.100.7",
                serverPort = 443,
                uuid = "4b1c9e2a-0000-4000-8000-1234567890ab",
                realityPublicKey = "A".repeat(43),
                realityShortId = "abcd",
                serverName = "cdn.example.test",
            )
        val success =
            CandidateRelayMeasurement.Succeeded(
                120,
                CandidateConfigurationProofs.relay(sampleResolvedRelayConfig()),
            )
        var state = FieldReportState()
        repeat(5) {
            val attempt = requireNotNull(fieldReportAttempt(profile, success, elapsedMillis = 9_000))
            state = state.record(attempt, network, epoch("2026-11-19T10:30:00Z"))
        }

        val report = requireNotNull(buildFieldReport(state.hours.single(), "1.4", setOf(reality))).toString()

        assertEquals(emptyList<String>(), schema.errors(contractJsonOf(report)))
        listOf("198.51.100.7", "4b1c9e2a", "cdn.example.test", "member-id-7f3a", "group-id-91c2", "abcd").forEach {
            assertFalse(it, report.contains(it))
        }
        assertTrue(report.contains("\"latency_ms_histogram\":[0,0,5,0,0,0,0,0]"))
        // A tag that is a hostname is never a server_ref, and a local configuration failure is not an attempt.
        assertNull(fieldReportAttempt(profile.copy(displayName = "edge.example.test"), success, 10))
        assertNull(
            fieldReportAttempt(profile, CandidateRelayMeasurement.Failed(CandidateMeasurementStage.Configuration), 10),
        )
    }

    @Test
    fun `a remote failure reports its typed stage and a pre-HTTP failure is an attempt`() {
        val profile =
            ProxyProfile.Hysteria2(
                id = "member",
                displayName = reality,
                groupId = "group",
                server = "198.51.100.7",
                serverPort = 443,
                password = "fixture",
            )

        fun stageOf(measured: CandidateRelayMeasurement) = fieldReportAttempt(profile, measured, 10)?.failureStage

        assertEquals(
            FieldFailureStage.QuicHandshake,
            stageOf(
                CandidateRelayMeasurement.TimedOut(CandidateMeasurementStage.Ready, FieldFailureStage.QuicHandshake),
            ),
        )
        assertEquals(
            FieldFailureStage.Unknown,
            stageOf(CandidateRelayMeasurement.Failed(CandidateMeasurementStage.Ready)),
        )
        assertEquals(
            FieldFailureStage.Dns,
            stageOf(CandidateRelayMeasurement.Failed(CandidateMeasurementStage.Http, FieldFailureStage.Dns)),
        )
        assertEquals(
            FieldFailureStage.Unknown,
            stageOf(CandidateRelayMeasurement.TimedOut(CandidateMeasurementStage.Http)),
        )
    }

    private val silentStall =
        FieldStall(FieldStallDirection.Download, FieldStallEndMode.Silence, FieldStallBytesBucket.From16kTo20k)

    private fun stallAttempt(
        stage: FieldFailureStage,
        stall: FieldStall?,
    ) = FieldReportAttempt(reality, "vless-reality", stage, 100, member, stall)

    @Test
    fun `a post-handshake stall reports its direction, end mode and bytes bucket and no other bucket does`() {
        val at = epoch("2026-11-19T10:30:00Z")
        var state = FieldReportState()
        repeat(5) { state = state.record(stallAttempt(FieldFailureStage.PostHandshakeStall, silentStall), network, at) }
        repeat(5) {
            val fin = silentStall.copy(endMode = FieldStallEndMode.Fin)
            state = state.record(stallAttempt(FieldFailureStage.PostHandshakeStall, fin), network, at)
        }
        repeat(5) { state = state.record(stallAttempt(FieldFailureStage.TlsHandshake, null), network, at) }
        repeat(5) { state = state.record(stallAttempt(FieldFailureStage.PostHandshakeStall, null), network, at) }

        val report = requireNotNull(buildFieldReport(state.hours.single(), "1.4", setOf(reality)))

        assertEquals(emptyList<String>(), schema.errors(report))
        assertEquals(
            2,
            report
                .getValue("schema_version")
                .jsonPrimitive.content
                .toInt(),
        )
        val buckets = report.getValue("buckets").jsonArray.map { it.jsonObject }
        assertEquals(4, buckets.size)

        fun JsonObject.stallFields() =
            listOf("stall_direction", "stall_end_mode", "stall_bytes_bucket").map { this[it]?.jsonPrimitive?.content }
        assertEquals(
            setOf(
                listOf("post_handshake_stall", "download", "silence", "16k_to_20k"),
                listOf("post_handshake_stall", "download", "fin", "16k_to_20k"),
                listOf("post_handshake_stall", null, null, null),
                listOf("tls_handshake", null, null, null),
            ),
            buckets.map { listOf(it.getValue("failure_stage").jsonPrimitive.content) + it.stallFields() }.toSet(),
        )
    }

    @Test
    fun `the schema rejects stall fields on a bucket that is not a post-handshake stall`() {
        val at = epoch("2026-11-19T10:30:00Z")
        var state = FieldReportState()
        repeat(5) { state = state.record(stallAttempt(FieldFailureStage.TlsHandshake, null), network, at) }
        val report = requireNotNull(buildFieldReport(state.hours.single(), "1.4", setOf(reality)))
        val bucket =
            report
                .getValue("buckets")
                .jsonArray
                .single()
                .jsonObject

        fun withBucket(extra: Pair<String, String>) =
            JsonObject(
                report +
                    ("buckets" to JsonArray(listOf(JsonObject(bucket + (extra.first to JsonPrimitive(extra.second)))))),
            )

        assertEquals(emptyList<String>(), schema.errors(report))
        listOf(
            "stall_direction" to "download",
            "stall_end_mode" to "silence",
            "stall_bytes_bucket" to "ge_64k",
        ).forEach { assertTrue(it.toString(), schema.errors(withBucket(it)).isNotEmpty()) }
        val success = JsonObject(bucket - "failure_stage" + ("outcome" to JsonPrimitive("success")))
        val withSuccess =
            JsonObject(
                report +
                    (
                        "buckets" to
                            JsonArray(listOf(JsonObject(success + ("stall_direction" to JsonPrimitive("download")))))
                    ),
            )
        assertTrue(schema.errors(withSuccess).isNotEmpty())
        val stalled =
            JsonObject(
                bucket + ("failure_stage" to JsonPrimitive("post_handshake_stall")) +
                    ("stall_end_mode" to JsonPrimitive("rst")),
            )
        val allowed = JsonObject(report + ("buckets" to JsonArray(listOf(stalled))))
        assertEquals(emptyList<String>(), schema.errors(allowed))
        val invalid = JsonObject(stalled + ("stall_end_mode" to JsonPrimitive("stuck")))
        assertTrue(schema.errors(JsonObject(report + ("buckets" to JsonArray(listOf(invalid))))).isNotEmpty())
    }

    @Test
    fun `a stalled measurement carries its stall and a non-stall failure carries none`() {
        val profile =
            ProxyProfile.Hysteria2(
                id = "member",
                displayName = reality,
                groupId = "group",
                server = "198.51.100.7",
                serverPort = 443,
                password = "fixture",
            )

        fun attempt(measured: CandidateRelayMeasurement) = requireNotNull(fieldReportAttempt(profile, measured, 10))

        val stalled =
            attempt(
                CandidateRelayMeasurement.TimedOut(
                    CandidateMeasurementStage.Http,
                    FieldFailureStage.PostHandshakeStall,
                    silentStall,
                ),
            )
        assertEquals(FieldFailureStage.PostHandshakeStall, stalled.failureStage)
        assertEquals(silentStall, stalled.stall)
        assertEquals(
            silentStall,
            attempt(
                CandidateRelayMeasurement.Failed(
                    CandidateMeasurementStage.Http,
                    FieldFailureStage.PostHandshakeStall,
                    silentStall,
                ),
            ).stall,
        )
        assertNull(
            attempt(
                CandidateRelayMeasurement.Failed(CandidateMeasurementStage.Http, FieldFailureStage.Dns, silentStall),
            ).stall,
        )
        assertNull(attempt(CandidateRelayMeasurement.Failed(CandidateMeasurementStage.Http)).stall)
    }

    @Test
    fun `a ledger file without stall fields still decodes and a stall bucket round-trips`() {
        val old =
            """{"hours":[{"startEpochMillis":0,"buckets":[{"serverRef":"$reality","protocol":"xhttp",""" +
                """"histogram":[5,0,0,0,0,0,0,0],"member":{"groupId":"group","memberId":"member"}}]}]}"""
        val decoded =
            RipDpiJson
                .decodeFromString(FieldReportState.serializer(), old)
                .hours
                .single()
                .buckets
                .single()
        assertNull(decoded.stallDirection)
        assertNull(decoded.stallEndMode)
        assertNull(decoded.stallBytesBucket)

        val state =
            FieldReportState().record(
                stallAttempt(FieldFailureStage.PostHandshakeStall, silentStall),
                network,
                epoch("2026-11-19T10:30:00Z"),
            )
        val text = RipDpiJson.encodeToString(FieldReportState.serializer(), state)
        assertEquals(state, RipDpiJson.decodeFromString(FieldReportState.serializer(), text))
        assertEquals(
            "16k_to_20k",
            state.hours
                .single()
                .buckets
                .single()
                .stallBytesBucket,
        )
    }

    @Test
    fun `an hour whose buckets all hold fewer than five attempts builds no report`() {
        var state = FieldReportState()
        repeat(
            4,
        ) {
            state =
                state.record(
                    FieldReportAttempt(reality, "xhttp", null, 10, member),
                    network,
                    epoch("2026-11-19T10:00:00Z"),
                )
        }

        assertNull(buildFieldReport(state.hours.single(), "1.4", setOf(reality)))
    }

    @Test
    fun `app version keeps major and minor only`() {
        assertEquals("1.4", fieldReportAppVersion("1.4.2-github"))
        assertEquals("12.0", fieldReportAppVersion("12.0"))
        assertNull(fieldReportAppVersion("1"))
        assertNull(fieldReportAppVersion("1.40000"))
        assertNull(fieldReportAppVersion(null))
    }

    @Test
    fun `revoked consent makes the next write delete the store`() =
        kotlinx.coroutines.test.runTest {
            var consent = true
            val file = File.createTempFile("field-report", ".json")
            val at = epoch("2026-11-19T10:00:00Z")
            val ledger = FieldReportLedger(file, { consent }, { at }, { network }, { null })
            ledger.update { it.record(FieldReportAttempt(reality, "xhttp", null, 10, member), network, at) }
            assertTrue(file.exists())
            assertNotNull(ledger.snapshot().hours.singleOrNull())

            consent = false
            ledger.update { it.record(FieldReportAttempt(reality, "xhttp", null, 10, member), network, at) }

            assertFalse(file.exists())
            assertEquals(FieldReportState(), ledger.snapshot())
        }
}

internal fun epoch(instant: String): Long = Instant.parse(instant).toEpochMilli()

internal fun contractJsonOf(text: String): JsonObject =
    kotlinx.serialization.json.Json
        .parseToJsonElement(text)
        .jsonObject
