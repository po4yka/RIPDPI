package com.poyka.ripdpi.diagnostics.dpi.suite

import com.poyka.ripdpi.diagnostics.dpi.dns.DnsAddressProbe
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityChecker
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsUdpProbe
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptResult
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.dpi.reach.OkHttpDomainReachabilityAttemptRunner
import com.poyka.ripdpi.diagnostics.dpi.reach.ReachabilityProbeEndpoint
import com.poyka.ripdpi.diagnostics.dpi.reach.ReachabilityProbeKind
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.SocketTimeoutException

class BlockpageEvidenceTest {
    @Test
    fun sharedUdpAddressWithUnavailableControlsAndRedirectIsInconclusive() =
        runTest {
            assertRedirectVerdict("http://203.0.113.10/", controlsAvailable = false, SuiteVerdict.INCONCLUSIVE)
        }

    @Test
    fun successfulDnsControlsCannotConfirmTheRedirectIsABlockPage() =
        runTest {
            assertRedirectVerdict("http://203.0.113.10/", controlsAvailable = true, SuiteVerdict.INCONCLUSIVE)
        }

    @Test
    fun knownBlockPageDestinationConfirmsDetectionWithoutDnsControls() =
        runTest {
            assertRedirectVerdict("https://blocked.mts.ru/", controlsAvailable = false, SuiteVerdict.DPI_DETECTED)
        }

    private suspend fun assertRedirectVerdict(
        location: String,
        controlsAvailable: Boolean,
        expected: SuiteVerdict,
    ) {
        val domains = listOf("first.example", "second.example")
        val control =
            DnsAddressProbe {
                if (!controlsAvailable) throw SocketTimeoutException()
                setOf("198.51.100.1")
            }
        val dns =
            DnsIntegrityChecker(DnsUdpProbe { listOf("203.0.113.10") }, control, control)
                .check(domains)
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(302)
                    .addHeader("Location", location)
                    .build(),
            )
            server.start()
            val http =
                OkHttpDomainReachabilityAttemptRunner(
                    endpointResolver = { host, _ -> ReachabilityProbeEndpoint("127.0.0.1", server.port, host) },
                )
            val scanner =
                DomainReachabilityScanner(
                    resolver = { listOf("203.0.113.10") },
                    attemptRunner = { host, kind, hints, requestedHost ->
                        if (kind == ReachabilityProbeKind.HTTP) {
                            http(host, kind, hints, requestedHost)
                        } else {
                            AttemptResult(AttemptStatus.OK, statusCode = 200)
                        }
                    },
                )
            val reach = scanner.scan(domains.take(1), dns.stubIps)
            val domainProbe = DpiSuiteProbeResult.DomainReachability(reach)
            val result =
                DpiSuiteVerdictAggregator.aggregate(
                    listOf(DpiSuiteProbeResult.DnsIntegrity(dns), domainProbe),
                )
            assertEquals(location, reach.single().http.detail)
            assertEquals(expected, DpiSuiteVerdictAggregator.aggregate(listOf(domainProbe)).verdict)
            assertEquals(expected, result.verdict)
            assertEquals(1, server.requestCount)
        }
    }
}
