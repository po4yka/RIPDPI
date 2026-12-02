package com.poyka.ripdpi.diagnostics.dpi.dns

import com.poyka.ripdpi.diagnostics.dpi.subnet.FakeSubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.IpRange
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetMetadata
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbeResult
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteVerdictAggregator
import com.poyka.ripdpi.diagnostics.dpi.suite.SuiteVerdict
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseOutcome
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseSemantics
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class DnsIntegrityCheckerTest {
    @Test
    fun disagreementObservedWhenUdpAndDohIpsDiffer() =
        runTest {
            val result =
                checker(
                    udp = { listOf("1.2.3.4") },
                    dohJson = { setOf("5.6.7.8") },
                    dohWire = { setOf("5.6.7.8") },
                ).check(listOf("blocked.example"))

            assertEquals(DnsIntegrityVerdict.DNS_DISAGREEMENT, result.domains.single().verdict)
        }

    @Test
    fun answersFromTheSameSlash24DoNotEstablishFullAgreement() =
        runTest {
            val result =
                checker(
                    udp = { listOf("104.16.132.229") },
                    dohJson = { setOf("104.16.132.10") },
                    dohWire = { setOf("104.16.132.10") },
                ).check(listOf("blocked.example"))

            assertEquals(DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT, result.domains.single().verdict)
        }

    @Test
    fun oneOverlappingReplyAndOneTimeoutDoNotEstablishFullAgreement() =
        runTest {
            val result =
                checker(
                    udp = { listOf("192.0.2.10") },
                    dohJson = { setOf("192.0.2.11") },
                    dohWire = { throw SocketTimeoutException() },
                ).check(listOf("audit.example"))

            assertEquals(DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT, result.domains.single().verdict)
            val aggregate = DpiSuiteVerdictAggregator.aggregate(listOf(DpiSuiteProbeResult.DnsIntegrity(result)))
            assertEquals(SuiteVerdict.INCONCLUSIVE, aggregate.verdict)
        }

    @Test
    fun conflictingEncryptedReplyIsNotHiddenByExactOverlapInTheOtherLane() =
        runTest {
            val result =
                checker(
                    udp = { listOf("192.0.2.10") },
                    dohJson = { setOf("192.0.2.10") },
                    dohWire = { setOf("198.51.100.1") },
                ).check(listOf("audit.example"))

            assertEquals(DnsIntegrityVerdict.DNS_DISAGREEMENT, result.domains.single().verdict)
        }

    @Test
    fun sharedAddressConfirmedByDnsIsNotAStubCandidate() =
        runTest {
            val result =
                checker(
                    udp = { listOf("192.0.2.10") },
                    dohJson = { setOf("192.0.2.10") },
                    dohWire = { setOf("192.0.2.10") },
                ).check(listOf("one.example", "two.example"))

            assertTrue(result.domains.all { it.verdict == DnsIntegrityVerdict.DNS_OK })
            assertTrue(result.stubIps.isEmpty())
        }

    @Test
    fun udpUnavailableWhenUdpTimesOutAndDohSucceeds() =
        runTest {
            val result =
                checker(
                    udp = { throw SocketTimeoutException("timed out") },
                    dohJson = { setOf("5.6.7.8") },
                    dohWire = { setOf("5.6.7.8") },
                ).check(listOf("blocked.example"))

            assertEquals(DnsIntegrityVerdict.UDP_UNAVAILABLE, result.domains.single().verdict)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun blackholedUdpIsBoundedPerDomainAndDomainsRunInParallel() =
        runTest {
            val domains = List(16) { index -> "d$index.example" }

            val result =
                checker(
                    udp = { awaitCancellation() },
                    dohJson = { setOf("5.6.7.8") },
                    dohWire = { setOf("5.6.7.8") },
                ).check(domains)

            assertTrue(result.domains.all { it.verdict == DnsIntegrityVerdict.UDP_UNAVAILABLE })
            assertEquals(20_000L, currentTime)
        }

    @Test
    fun fakeIpDetectedWhenUdpReturns19818Range() =
        runTest {
            val result =
                checker(
                    udp = { listOf("198.18.0.1") },
                    dohJson = { setOf("5.6.7.8") },
                    dohWire = { setOf("5.6.7.8") },
                ).check(listOf("blocked.example"))

            assertEquals(DnsIntegrityVerdict.FAKE_IP, result.domains.single().verdict)
        }

    @Test
    fun disagreementWhenUdpReturnsNxdomainAndDohSucceeds() =
        runTest {
            val result =
                checker(
                    udp = { listOf(DnsWireBuilder.NXDOMAIN) },
                    dohJson = { setOf("5.6.7.8") },
                    dohWire = { setOf("5.6.7.8") },
                ).check(listOf("blocked.example"))

            assertEquals(DnsIntegrityVerdict.DNS_DISAGREEMENT, result.domains.single().verdict)
        }

    @Test
    fun stubIpsCollectedFromRepeatedUdpResponses() =
        runTest {
            val result =
                checker(
                    udp = { listOf("203.0.113.10") },
                    dohJson = { setOf("203.0.113.20") },
                    dohWire = { setOf("203.0.113.20") },
                ).check(listOf("one.example", "two.example", "three.example"))

            assertTrue("203.0.113.10" in result.stubIps)
        }

    @Test
    fun repeatedUdpAddressNeedsTwoDistinctNamesWithCompleteAgreeingControls() =
        runTest {
            val ip = "192.0.2.10"
            val domains =
                listOf(
                    "one.example",
                    "ONE.EXAMPLE.",
                    "partial.example",
                    "conflict.example",
                    "offline.example",
                    "negative.example",
                )
            val result =
                checker(
                    udp = { listOf(ip) },
                    dohJson = { domain ->
                        when (domain) {
                            "offline.example" -> throw SocketTimeoutException()
                            "negative.example" -> setOf(DnsWireBuilder.NXDOMAIN)
                            else -> setOf("198.51.100.1")
                        }
                    },
                    dohWire = { domain ->
                        when (domain) {
                            "offline.example", "partial.example" -> throw SocketTimeoutException()
                            "conflict.example" -> setOf("203.0.113.1")
                            "negative.example" -> setOf(DnsWireBuilder.NXDOMAIN)
                            else -> setOf("198.51.100.1")
                        }
                    },
                ).check(domains)

            assertTrue(result.stubIps.isEmpty())
            val observations = result.domains.associateBy { it.domain }
            assertTrue(observations.values.all { it.udpIps == setOf(ip) })
            assertEquals(domains.toSet(), observations.keys)
            val offline = observations.getValue("offline.example")
            assertEquals(DnsResponseOutcome.TIMEOUT, offline.dohJsonResponse?.outcome)
            assertEquals(DnsResponseOutcome.TIMEOUT, offline.dohWireResponse?.outcome)
            val conflict = observations.getValue("conflict.example")
            assertEquals(setOf("198.51.100.1"), conflict.dohJsonIps)
            assertEquals(setOf("203.0.113.1"), conflict.dohWireIps)
        }

    @Test
    fun emptyDohDoesNotProveBlocking() =
        runTest {
            val result =
                checker(
                    udp = { listOf("1.2.3.4") },
                    dohJson = { emptySet() },
                    dohWire = { emptySet() },
                ).check(listOf("blocked.example"))

            assertEquals(0, result.dohBlocked)
            assertEquals(DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE, result.domains.single().verdict)
        }

    @Test
    fun stubIpPreflightUsesDnsEvidenceWithoutDoq() =
        runTest {
            val checks =
                DnsIntegrityChecker(
                    udpProbe = DnsUdpProbe { listOf("198.18.0.2") },
                    dohJsonProbe = DnsAddressProbe { setOf("1.1.1.1") },
                    dohWireProbe = DnsAddressProbe { setOf("1.1.1.1") },
                    doqProbe =
                        DoqIntegrityProbe(
                            client =
                                object : DoqQuicClient {
                                    override suspend fun exchange(
                                        endpoint: String,
                                        port: Int,
                                        tlsServerName: String,
                                        query: ByteArray,
                                        timeoutMs: Long,
                                    ): ByteArray = error("Stub IP preflight does not need DoQ")
                                },
                        ),
                )

            assertEquals(setOf("198.18.0.2"), checks.collectStubIps(listOf("one.test", "two.test")))
        }

    @Test
    fun doqProbeReceivesDohCrossCheckResults() =
        runTest {
            val result =
                DnsIntegrityChecker(
                    udpProbe = DnsUdpProbe { listOf("1.2.3.4") },
                    dohJsonProbe = cloudflareObservation("5.6.7.8"),
                    dohWireProbe = cloudflareObservation("5.6.7.8"),
                    doqProbe = probeWithResponse("9.9.9.9"),
                ).check(listOf("blocked.example"))

            val doq = result.doqResults.single()
            assertEquals(DoqVerdict.DOQ_INTEGRITY_DIVERGENT, doq.verdict)
            assertEquals(listOf(DoqBaselineLane.JSON, DoqBaselineLane.WIRE), doq.baseline.map { it.lane })
            assertEquals(listOf("cloudflare-dns.com", "cloudflare-dns.com"), doq.baseline.map { it.answer.resolver })
        }

    @Test
    fun conflictingDohLanesDoNotBecomeAgreementWithDoq() =
        runTest {
            val result =
                DnsIntegrityChecker(
                    udpProbe = DnsUdpProbe { listOf("192.0.2.10") },
                    dohJsonProbe = cloudflareObservation("192.0.2.10"),
                    dohWireProbe = cloudflareObservation("198.51.100.1"),
                    doqProbe = probeWithResponse("192.0.2.10"),
                ).check(listOf("blocked.example"))

            val doq = result.doqResults.single()
            assertEquals(DoqVerdict.DOQ_BASELINE_CONFLICT, doq.verdict)
            assertEquals(
                listOf(listOf("192.0.2.10"), listOf("198.51.100.1")),
                doq.baseline.map { it.answer.addresses },
            )
        }

    @Test
    fun mixedBootstrapProvidersAreExcludedFromBootstrapAwareDohProbes() =
        runTest {
            val dohJson = RecordingBootstrapAwareProbe(setOf("5.6.7.8"))
            val dohWire = RecordingBootstrapAwareProbe(setOf("5.6.7.8"))

            val result =
                DnsIntegrityChecker(
                    udpProbe = DnsUdpProbe { listOf("5.6.7.8") },
                    dohJsonProbe = dohJson,
                    dohWireProbe = dohWire,
                    dohBootstrapDetector = mixedGoogleBootstrapDetector(),
                ).check(listOf("blocked.example"))

            assertEquals(BootstrapVerdict.MIXED, result.dohBootstrapResults.single().verdict)
            assertEquals(setOf("dns.google"), dohJson.excludedHostnames)
            assertEquals(setOf("dns.google"), dohWire.excludedHostnames)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun udpRetryDelayCanBeCancelled() =
        runTest {
            val probe =
                DatagramSocketDnsUdpProbe(
                    servers = listOf("300.300.300.300"),
                    retries = 1,
                    retryDelayMs = 60_000,
                    dispatcher = StandardTestDispatcher(testScheduler),
                )
            val job = launch { probe.resolveA("blocked.example") }

            runCurrent()

            assertTrue(job.isActive)
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        }

    private fun checker(
        udp: suspend (String) -> List<String>,
        dohJson: suspend (String) -> Set<String>,
        dohWire: suspend (String) -> Set<String>,
        dohBootstrapDetector: DohBootstrapSpoofingDetector? = null,
    ): DnsIntegrityChecker =
        DnsIntegrityChecker(
            udpProbe =
                object : DnsUdpProbe {
                    override suspend fun resolveA(domain: String): List<String> = udp(domain)
                },
            dohJsonProbe =
                object : DnsAddressProbe {
                    override suspend fun resolveA(domain: String): Set<String> = dohJson(domain)
                },
            dohWireProbe =
                object : DnsAddressProbe {
                    override suspend fun resolveA(domain: String): Set<String> = dohWire(domain)
                },
            dohBootstrapDetector = dohBootstrapDetector,
        )

    private fun cloudflareObservation(ip: String): SemanticDnsAddressProbe =
        object : SemanticDnsAddressProbe {
            override suspend fun resolveResponse(
                domain: String,
                excludedDohHostnames: Set<String>,
            ): DnsProbeAnswer =
                DnsProbeAnswer(
                    addresses = listOf(ip),
                    response = DnsResponseSemantics(outcome = DnsResponseOutcome.ANSWER, rcode = 0),
                    resolver = "cloudflare-dns.com",
                    dohProfile = DohResolverProfile.CLOUDFLARE_STANDARD,
                )
        }

    private fun probeWithResponse(ip: String): DoqIntegrityProbe =
        DoqIntegrityProbe(
            client =
                object : DoqQuicClient {
                    override suspend fun exchange(
                        endpoint: String,
                        port: Int,
                        tlsServerName: String,
                        query: ByteArray,
                        timeoutMs: Long,
                    ): ByteArray = dnsResponse(query.transactionId(), ip)
                },
            providers =
                listOf(
                    DoqProvider("test", "cloudflare-dns.com", dohProfile = DohResolverProfile.CLOUDFLARE_STANDARD),
                ),
            timeoutMs = 1_000,
        )

    private fun ByteArray.transactionId(): Int =
        ((this[2].toInt() and 0xFF) shl Byte.SIZE_BITS) or (this[3].toInt() and 0xFF)

    private fun dnsResponse(
        transactionId: Int,
        ip: String,
    ): ByteArray = DoqIntegrityProbeTestFixtures.dnsResponse("blocked.example", transactionId, ip)

    private fun mixedGoogleBootstrapDetector(): DohBootstrapSpoofingDetector =
        DohBootstrapSpoofingDetector(
            resolver = { listOf("8.8.8.8", "1.2.3.4") },
            metadata =
                FakeSubnetMetadataLookup(
                    records =
                        listOf(
                            SubnetMetadata(IpRange("8.8.8.0/24"), asn = 15169, org = "Google LLC", country = "US"),
                            SubnetMetadata(IpRange("1.2.3.0/24"), asn = 12389, org = "Rostelecom", country = "RU"),
                        ),
                    ipToAsn = mapOf("8.8.8.8" to 15169, "1.2.3.4" to 12389),
                    ipToSubnet = mapOf("1.2.3.4" to IpRange("1.2.3.0/24")),
                ),
            providers = listOf(DohProviderFilter("Google", "dns.google", "as(15169)")),
        )

    private class RecordingBootstrapAwareProbe(
        private val result: Set<String>,
    ) : BootstrapFilterableDnsAddressProbe {
        var excludedHostnames: Set<String> = emptySet()
            private set

        override suspend fun resolveA(
            domain: String,
            excludedDohHostnames: Set<String>,
        ): Set<String> {
            excludedHostnames = excludedDohHostnames
            return result
        }

        override suspend fun resolveA(domain: String): Set<String> = result
    }
}
