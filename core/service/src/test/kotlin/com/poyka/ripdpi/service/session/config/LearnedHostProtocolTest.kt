package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpoch
import com.poyka.ripdpi.serialization.RipDpiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedHostProtocolTest {
    @Test
    fun `only the current scope can recheck and each action addresses the selected revision`() {
        val response =
            LearnedHostResponse
                .decode(
                    """
                    {
                      "status":"ok","activeScopeKey":"cell",
                      "entries":[
                        {"scopeKey":"cell","host":"example.org","revision":"c1","preferredGroups":[2],
                         "groupStats":[{"groupIndex":2,"successCount":12,"failureCount":1,"lastSuccessAtMs":23,
                                        "lastFailureAtMs":15,"penaltyUntilMs":0}],
                         "updatedAtMs":23,"lastBlockSignal":"silent_drop","lastBlockProvider":"filter"},
                        {"scopeKey":"wifi","host":"example.org","revision":"w2","preferredGroups":[],"groupStats":[],"updatedAtMs":5}
                      ],"nextScopeKey":"wifi","nextHost":"example.org","futureField":true
                    }
                    """.trimIndent(),
                )

        val rows = response.page(null, "cell") as LearnedHostList.Available
        for (scope in listOf("wifi", null)) {
            val handover = response.page(null, scope) as LearnedHostList.Available
            assertTrue(handover.hosts.none { it.canRecheck })
            assertEquals(rows.hosts.size, handover.hosts.size)
        }

        val (cell, wifi) = rows.hosts
        assertTrue(cell.canRecheck)
        assertFalse(wifi.canRecheck)
        assertEquals(listOf(2), cell.preferredGroups)
        assertEquals(12L, cell.groupStats.getValue(2).successCount)
        assertEquals("silent_drop", cell.lastBlockSignal)
        assertEquals(LearnedHostCursor("wifi", "example.org"), rows.next)
        assertWire(
            """{"action":"recheck","host":"example.org","scopeKey":"cell","revision":"c1"}""",
            LearnedHostRequest.recheck(cell),
        )
        assertWire(
            """{"action":"forget","host":"example.org","scopeKey":"wifi","revision":"w2"}""",
            LearnedHostRequest.forget(wifi),
        )
        assertWire(
            """{"action":"list","afterScopeKey":"wifi","afterHost":"example.org","query":"ample"}""",
            LearnedHostRequest.list(rows.next, "ample"),
        )
    }

    @Test
    fun `empty pages and failed operations remain distinct`() {
        assertEquals(
            LearnedHostList.Available(emptyList()),
            LearnedHostResponse.decode("""{"status":"ok","entries":[]}""").page(null, null),
        )
        listOf(
            """{"status":"ok"}""",
            """{"status":"busy","entries":[]}""",
            """{"status":"ok","entries":[],"nextScopeKey":"wifi"}""",
        ).forEach { assertEquals(LearnedHostList.Failed, LearnedHostResponse.decode(it).page(null, null)) }
        val statuses =
            mapOf(
                "ok" to LearnedHostActionResult.Answered,
                "stale" to LearnedHostActionResult.Stale,
                "busy" to LearnedHostActionResult.Busy,
                "unavailable" to LearnedHostActionResult.Unavailable,
                "inconclusive" to LearnedHostActionResult.NoReply,
                "failed" to LearnedHostActionResult.Failed,
                "futureStatus" to LearnedHostActionResult.Failed,
            )
        for ((status, expected) in statuses) {
            assertEquals(
                expected,
                LearnedHostResponse.decode("""{"status":"$status"}""").actionResult(LearnedHostActionResult.Answered),
            )
        }
    }

    @Test
    fun `the current network must still match before the probed result can change the entry`() {
        val host =
            LearnedHostEntry("wifi", "example.org", true, emptyList(), emptyMap(), 1, null, null, null, revision = "r")
        val firstEpoch = object : DiagnosticsNetworkEpoch {}
        val nextEpoch = object : DiagnosticsNetworkEpoch {}
        for ((afterProbe, afterEpoch) in listOf(
            "wifi" to firstEpoch,
            "cell" to nextEpoch,
            null to null,
            "wifi" to nextEpoch,
        )) {
            var epoch: DiagnosticsNetworkEpoch? = firstEpoch
            var scope: String? = "wifi"
            var confirmed = false
            val result =
                recheckLearnedHost(host, { scope }, { epoch }) { command ->
                    when (command.action) {
                        "recheck" -> {
                            scope = afterProbe
                            epoch = afterEpoch
                            LearnedHostResponse.decode("""{"status":"ready","confirmation":"token"}""")
                        }

                        "confirm" -> {
                            assertWire(
                                """{"action":"confirm","scopeKey":"wifi","host":"example.org",
                                   "revision":"r","confirmation":"token"}""",
                                command,
                            )
                            confirmed = true
                            LearnedHostResponse("ok")
                        }

                        else -> {
                            error("Unexpected action")
                        }
                    }
                }
            assertEquals(afterProbe == "wifi" && afterEpoch == firstEpoch, confirmed)
            assertEquals(
                if (confirmed) LearnedHostActionResult.Answered else LearnedHostActionResult.Unavailable,
                result,
            )
        }
        for (response in listOf(LearnedHostResponse("ready"), LearnedHostResponse("ok"), null)) {
            assertEquals(
                LearnedHostActionResult.Failed,
                recheckLearnedHost(host, { "wifi" }, { firstEpoch }) { response },
            )
        }
    }

    private fun assertWire(
        expected: String,
        request: LearnedHostRequest,
    ) {
        assertEquals(RipDpiJson.parseToJsonElement(expected), RipDpiJson.parseToJsonElement(request.encode()))
    }
}
