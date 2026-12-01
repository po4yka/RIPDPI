package com.poyka.ripdpi.ui.screens.diagnostics.state

import android.app.Application
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.diagnostics.dpi.dns.BootstrapVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapResult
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
    fun dnsIntegrityMapperSurfacesDohBootstrapTrustRows() {
        val uiModel =
            DnsIntegrityResult(
                domains = emptyList(),
                stubIps = emptySet(),
                dohBlocked = 0,
                dohBootstrapResults =
                    listOf(
                        DohBootstrapResult(
                            providerName = "Google",
                            dohHostname = "dns.google",
                            bootstrapIp = "1.2.3.4",
                            discoveredAsn = 12389,
                            discoveredOrg = "Rostelecom",
                            verdict = BootstrapVerdict.SPOOFED,
                            expectedFilter = "as(15169)",
                        ),
                    ),
            ).toUiModel(stringResolver)

        val row = uiModel.dohBootstrapRows.single()
        assertEquals("Google", row.provider)
        assertEquals("dns.google", row.hostname)
        assertEquals("spoofed", row.verdict)
        assertEquals("1.2.3.4 · AS12389 · Rostelecom", row.detail)
        assertEquals(DiagnosticsTone.Warning, row.tone)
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
