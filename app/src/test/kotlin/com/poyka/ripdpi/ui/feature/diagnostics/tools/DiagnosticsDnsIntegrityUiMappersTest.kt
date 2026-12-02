package com.poyka.ripdpi.ui.feature.diagnostics.tools

import android.app.Application
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.diagnostics.dpi.dns.BootstrapVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityDomainResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapAddress
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapResult
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbeResult
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseOutcome
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseSemantics
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.toDpiSuiteProbeRowUiModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DiagnosticsDnsIntegrityUiMappersTest {
    private val stringResolver = ResourceStringResolver()

    @Test
    fun mixedBootstrapShowsEveryAddressAndFlagsTheSuiteRow() {
        val result =
            DnsIntegrityResult(
                domains = emptyList(),
                stubIps = emptySet(),
                dohBlocked = 0,
                dohBootstrapResults =
                    listOf(
                        DohBootstrapResult(
                            providerName = "Google",
                            dohHostname = "dns.google",
                            addresses =
                                listOf(
                                    DohBootstrapAddress("8.8.8.8", 15169, "Google LLC", BootstrapVerdict.OK),
                                    DohBootstrapAddress("1.2.3.4", 12389, "Rostelecom", BootstrapVerdict.SPOOFED),
                                ),
                            expectedFilter = "as(15169)",
                        ),
                    ),
            )

        val row = result.toUiModel(stringResolver).dohBootstrapRows.single()
        assertEquals("Google", row.provider)
        assertEquals("dns.google", row.hostname)
        assertEquals("Mixed address results", row.verdict)
        assertEquals("8.8.8.8 · AS15169 · Google LLC · ok\n1.2.3.4 · AS12389 · Rostelecom · spoofed", row.detail)
        assertEquals(DiagnosticsTone.Warning, row.tone)
        val suiteRow = DpiSuiteProbeResult.DnsIntegrity(result).toDpiSuiteProbeRowUiModel(stringResolver)
        assertEquals(DiagnosticsTone.Warning, suiteRow.tone)
        assertEquals(row.detail, suiteRow.detailRows.single().detail)
    }

    @Test
    fun perDomainDnsDetailsShowCandidateSourceAndUnavailableControls() {
        val candidate = "192.0.2.8"
        val answered =
            DnsIntegrityDomainResult(
                "one.test",
                DnsIntegrityVerdict.DNS_DISAGREEMENT,
                listOf(candidate),
                setOf("198.51.100.8"),
                setOf("198.51.100.8"),
            )
        val timeout = DnsResponseSemantics(outcome = DnsResponseOutcome.TIMEOUT)
        val unavailable =
            DnsIntegrityDomainResult(
                "other.test",
                DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE,
                listOf("203.0.113.17"),
                emptySet(),
                emptySet(),
                dohJsonResponse = timeout,
                dohWireResponse = timeout,
            )
        val result = DnsIntegrityResult(listOf(answered, unavailable), setOf(candidate), 0)
        val rows = result.toUiModel(stringResolver).rows

        assertEquals("192.0.2.8 (DNS candidate)", rows.first().udpAnswer)
        assertEquals("203.0.113.17", rows.last().udpAnswer)
        val details = DpiSuiteProbeResult.DnsIntegrity(result).toDpiSuiteProbeRowUiModel(stringResolver).detailRows
        assertEquals(listOf("one.test", "other.test"), details.map { it.label })
        assertEquals(
            "DNS · UDP · 192.0.2.8 (DNS candidate)\nDNS · DoH JSON · 198.51.100.8\nDNS · DoH wire · 198.51.100.8",
            details.first().detail,
        )
        assertEquals(
            "DNS · UDP · 203.0.113.17\n" +
                "DNS · DoH JSON · No response before timeout\n" +
                "DNS · DoH wire · No response before timeout",
            details.last().detail,
        )
    }

    private class ResourceStringResolver : StringResolver {
        override fun getQuantityString(
            resId: Int,
            quantity: Int,
            vararg formatArgs: Any,
        ): String =
            org.robolectric.RuntimeEnvironment
                .getApplication()
                .resources
                .getQuantityString(resId, quantity, *formatArgs)

        private val application: Application = RuntimeEnvironment.getApplication()

        override fun getString(
            resId: Int,
            vararg formatArgs: Any,
        ): String = application.getString(resId, *formatArgs)
    }
}
