package com.poyka.ripdpi.ui.screens.diagnostics.state

import android.app.Application
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.diagnostics.dpi.subnet.WhitelistedSubnetResult
import com.poyka.ripdpi.platform.StringResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DiagnosticsIpv4WhitelistUiMapperTest {
    private val stringResolver = ResourceStringResolver()

    @Test
    fun checkResultsMapToRowsAndCsv() =
        runTest {
            val results =
                listOf(
                    WhitelistedSubnetResult(
                        provider = "Yandex",
                        cidr = "203.0.113.0/24",
                        asn = 13238,
                        httpsResponseCount = 3,
                        tlsFailureCount = 1,
                        aliveSampled = 25,
                        subnetAliveMin = 3,
                    ),
                    WhitelistedSubnetResult(
                        provider = "VK",
                        cidr = "192.0.2.0/24",
                        asn = 28709,
                        httpsResponseCount = 1,
                        tlsFailureCount = 0,
                        aliveSampled = 25,
                        subnetAliveMin = 3,
                    ),
                )

            val model = results.toIpv4WhitelistUiModel(stringResolver)

            assertEquals(DiagnosticsIpv4WhitelistState.Complete, model.state)
            assertEquals("whitelisted", model.rows.first().verdict)
            assertEquals(DiagnosticsTone.Positive, model.rows.first().tone)
            assertEquals("regular", model.rows.last().verdict)
            assertEquals(DiagnosticsTone.Neutral, model.rows.last().tone)
            assertEquals(
                "provider,cidr,alive_count,whitelisted,asn,sampled_count,https_response_count,tls_failure_count\n" +
                    "Yandex,203.0.113.0/24,4,true,13238,25,3,1\n" +
                    "VK,192.0.2.0/24,1,false,28709,25,1,0\n",
                model.csv,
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
