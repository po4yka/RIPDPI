package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticsTelegramPresentationTest {
    @Test
    fun `DC details represent each port and historical reachability without truncating IPv6`() {
        assertEquals(
            TelegramDcPresentation("DC1", "ok", 42, "[2001:db8::1]:443", "direct_route_experiment", "stable", null),
            parseTelegramDcResult(
                "DC1:ok:42ms:address=[2001:db8::1]:443;family=ipv6;path=direct_route_experiment;route=stable",
            ),
        )
        assertEquals(
            TelegramDcPresentation("DC1", "fail", null, "[2001:db8::1]:80", "direct", null, "tcp_connect"),
            parseTelegramDcResult("DC1:fail::address=[2001:db8::1]:80;family=ipv6;path=direct;stage=tcp_connect"),
        )
        assertEquals(
            TelegramDcPresentation("dc1", "ok", 45, "443:fail,80:ok:45ms", null, null, null),
            parseTelegramDcResult("dc1:reachable=true:medianRttMs=45:ports=443:fail,80:ok:45ms"),
        )
        assertEquals(
            TelegramDcPresentation("DC1", "ok", 42, null, null, null, null),
            parseTelegramDcResult("DC1:ok:42ms"),
        )
        assertEquals(
            TelegramDcPresentation("DC1", "invalid_target", null, null, "direct_route_experiment", null, null),
            parseTelegramDcResult("DC1:invalid_target::path=direct_route_experiment"),
        )
        assertNull(parseTelegramDcResult("dc_probe_aborted:cancelled"))
    }

    @Test
    fun `all native status and verdict codes are localized and unknown evidence has no mapping`() {
        val statuses =
            listOf(
                "ok",
                "slow",
                "stalled",
                "blocked",
                "partial",
                "error",
                "cancelled",
                "deadline_exceeded",
                "unknown",
                "not_run",
                "unreachable",
            )
        assertEquals(
            statuses.size,
            statuses
                .map(::telegramStatusLabelRes)
                .filterNotNull()
                .distinct()
                .size,
        )
        assertNull(telegramStatusLabelRes("Provider_Custom_Status"))
        assertNull(telegramStatusLabelRes("Slow"))
    }

    @Test
    fun `transfer error codes become labels and unknown codes get a general label`() {
        val strings =
            object : StringResolver {
                override fun getString(
                    resId: Int,
                    vararg formatArgs: Any,
                ): String = (listOf(resId) + formatArgs).joinToString()

                override fun getQuantityString(
                    resId: Int,
                    quantity: Int,
                    vararg formatArgs: Any,
                ): String = error("not used")
            }

        assertEquals("${R.string.diagnostics_stages_http_status}, 503", strings.telegramErrorLabel("http_status_503"))
        assertEquals("${R.string.diagnostics_ip_timeout}", strings.telegramErrorLabel("transfer_timeout"))
        assertEquals("${R.string.diagnostics_telegram_status_stalled}", strings.telegramErrorLabel("stalled"))
        val unknown = strings.telegramErrorLabel("new_native_code")
        assertEquals(unknown, strings.telegramErrorLabel("probe_aborted:other"))
        assertFalse("new_native_code" in unknown)
    }
}
