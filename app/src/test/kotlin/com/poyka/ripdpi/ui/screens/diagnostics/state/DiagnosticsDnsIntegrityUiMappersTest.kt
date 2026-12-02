package com.poyka.ripdpi.ui.screens.diagnostics.state

import android.app.Application
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.diagnostics.dpi.dns.BootstrapVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapAddress
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapResult
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbeResult
import com.poyka.ripdpi.platform.StringResolver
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
