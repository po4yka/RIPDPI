package com.poyka.ripdpi.ui.feature.diagnostics.tools

import android.app.Application
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.diagnostics.dpi.subnet.WhitelistedSubnetResult
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.screens.diagnostics.state.tools.toIpv4WhitelistUiModel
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
                        tcpReachableCount = 4,
                        httpsResponseCount = 3,
                        httpsSuccessCount = 2,
                        tlsFailureCount = 1,
                        aliveSampled = 25,
                    ),
                    WhitelistedSubnetResult(
                        provider = "VK",
                        cidr = "192.0.2.0/24",
                        asn = 28709,
                        tcpReachableCount = 3,
                        httpsResponseCount = 0,
                        httpsSuccessCount = 0,
                        tlsFailureCount = 3,
                        aliveSampled = 25,
                    ),
                )

            val model = results.toIpv4WhitelistUiModel(stringResolver)

            assertEquals(DiagnosticsIpv4WhitelistState.Complete, model.state)
            assertEquals(results, model.rows)
            assertEquals(
                "provider,cidr,alive_count,whitelisted,asn,sampled_count,https_response_count,tls_failure_count," +
                    "https_success_count\n" +
                    "Yandex,203.0.113.0/24,4,,13238,25,3,1,2\n" +
                    "VK,192.0.2.0/24,3,,28709,25,0,3,0\n",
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
