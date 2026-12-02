package com.poyka.ripdpi.diagnostics.dpi.dns

import com.poyka.ripdpi.diagnostics.dpi.subnet.FakeSubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.IpRange
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetMetadata
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetMetadataLookup
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DohBootstrapSpoofingDetectorTest {
    @Test
    fun cancellationReturnsWhileAPlatformLookupStillOwnsItsWorker() =
        runTest {
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val job =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    resolveBlockingDohBootstrap {
                        started.countDown()
                        try {
                            check(release.await(5, TimeUnit.SECONDS))
                            listOf("192.0.2.1")
                        } finally {
                            finished.countDown()
                        }
                    }
                }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                job.cancelAndJoin()
                assertEquals(1L, finished.count)
            } finally {
                release.countDown()
            }
            assertTrue(finished.await(5, TimeUnit.SECONDS))
        }

    @Test
    fun resolveAndMetadataLookupRunOnTheIoDispatcher() =
        runTest {
            val ioThreads = Executors.newSingleThreadExecutor { task -> Thread(task, IoThreadName) }
            try {
                val threads = Collections.synchronizedList(mutableListOf<String>())

                fun recordThread() {
                    threads += Thread.currentThread().name.substringBefore(" @")
                }

                val lookup = metadata()
                val recordingLookup =
                    object : SubnetMetadataLookup by lookup {
                        override fun asnForIp(ip: String): Int? {
                            recordThread()
                            return lookup.asnForIp(ip)
                        }
                    }
                val detector =
                    DohBootstrapSpoofingDetector(
                        resolver = { _ -> listOf("8.8.8.8").also { recordThread() } },
                        metadata = recordingLookup,
                        providers = listOf(DohProviderFilter("Google", "dns.google", "as(15169)")),
                        ioDispatcher = ioThreads.asCoroutineDispatcher(),
                    )

                detector.checkAll()

                assertTrue(threads.size >= 2)
                assertEquals(setOf(IoThreadName), threads.toSet())
            } finally {
                ioThreads.shutdown()
            }
        }

    @Test
    fun legitimateGoogleDohIpReturnsOk() =
        runTest {
            val detector =
                detector(
                    resolver = mapResolver("dns.google" to listOf("8.8.8.8")),
                    metadata = metadata(),
                    providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169) || org("google")""")),
                )

            val result = detector.checkAll().getValue("Google")

            assertEquals(BootstrapVerdict.OK, result.verdict)
            assertEquals("8.8.8.8", result.addresses.single().ip)
            assertEquals(15169, result.addresses.single().discoveredAsn)
            assertEquals("Google LLC", result.addresses.single().discoveredOrg)
        }

    @Test
    fun spoofedBootstrapIpReturnsSpoofedWithDiscoveredAsn() =
        runTest {
            val detector =
                detector(
                    resolver = mapResolver("dns.google" to listOf("1.2.3.4")),
                    metadata = metadata(),
                    providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169) || org("google")""")),
                )

            val result = detector.checkAll().getValue("Google")

            assertEquals(BootstrapVerdict.SPOOFED, result.verdict)
            assertEquals("1.2.3.4", result.addresses.single().ip)
            assertEquals(12389, result.addresses.single().discoveredAsn)
            assertEquals("Rostelecom", result.addresses.single().discoveredOrg)
        }

    @Test
    fun addressUnknownToEveryMetadataSourceIsNotReportedAsSpoofed() =
        runTest {
            val detector =
                detector(
                    resolver = mapResolver("cloudflare-dns.com" to listOf("104.16.248.249")),
                    metadata = metadata(),
                    providers =
                        listOf(
                            DohProviderFilter("Cloudflare", "cloudflare-dns.com", """as(13335) || org("cloudflare")"""),
                        ),
                )

            val result = detector.checkAll().getValue("Cloudflare")

            assertEquals(BootstrapVerdict.RESOLVE_FAILED, result.verdict)
            assertEquals("104.16.248.249", result.addresses.single().ip)
        }

    @Test
    fun nonPublicAddressIsSpoofedEvenWhenNoMetadataKnowsIt() =
        runTest {
            val sinkholes =
                mapOf(
                    "loopback" to "127.0.0.1",
                    "loopback v6" to "::1",
                    "any-local" to "0.0.0.0",
                    "any-local v6" to "::",
                    "private" to "10.10.34.35",
                    "private 192.168" to "192.168.1.1",
                    "private v6 (ULA)" to "fd00::1",
                    "link-local" to "169.254.1.1",
                    "link-local v6" to "fe80::1",
                    "reserved CGNAT" to "100.64.0.1",
                    "reserved benchmark" to "198.18.0.1",
                    "reserved 240/4" to "240.0.0.1",
                    "broadcast" to "255.255.255.255",
                    "multicast" to "224.0.0.1",
                )
            val verdicts =
                sinkholes.mapValues { (_, address) ->
                    detector(
                        resolver = mapResolver("dns.google" to listOf(address)),
                        metadata = metadata(),
                        providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169)""")),
                    ).checkAll().getValue("Google").verdict
                }

            assertEquals(sinkholes.mapValues { BootstrapVerdict.SPOOFED }, verdicts)
        }

    @Test
    fun matchingAndSinkholeAddressesProduceAMixedResultInEitherOrder() =
        runTest {
            val addresses = listOf("8.8.8.8", "127.0.0.2")
            for (answer in listOf(addresses, addresses.reversed())) {
                val result =
                    detector(
                        resolver = mapResolver("dns.google" to answer),
                        metadata = metadata(),
                        providers = listOf(DohProviderFilter("Google", "dns.google", "as(15169)")),
                    ).checkAll().getValue("Google")

                assertEquals(BootstrapVerdict.MIXED, result.verdict)
                assertEquals(
                    mapOf("8.8.8.8" to BootstrapVerdict.OK, "127.0.0.2" to BootstrapVerdict.SPOOFED),
                    result.addresses.associate { it.ip to it.verdict },
                )
            }
        }

    @Test
    fun metadataIoFailureRetainsOtherAddressesAndTheOtherProvider() =
        runTest {
            val known = metadata()
            val sometimesUnavailable =
                object : SubnetMetadataLookup by known {
                    override fun asnForIp(ip: String): Int? =
                        when (ip) {
                            "1.2.3.4" -> throw IOException("metadata unavailable")
                            "127.0.0.2" -> 64500
                            else -> known.asnForIp(ip)
                        }

                    override fun orgTermsForIp(ip: String): Set<String> =
                        if (ip == "127.0.0.2") throw IOException("owner unavailable") else known.orgTermsForIp(ip)
                }
            val results =
                detector(
                    resolver =
                        mapResolver(
                            "dns.google" to listOf("1.2.3.4", "127.0.0.2", "8.8.8.8"),
                            "cloudflare-dns.com" to listOf("1.1.1.1"),
                        ),
                    metadata = sometimesUnavailable,
                    providers =
                        listOf(
                            DohProviderFilter("Google", "dns.google", "as(15169)"),
                            DohProviderFilter("Cloudflare", "cloudflare-dns.com", "as(13335)"),
                        ),
                ).checkAll()

            val google = results.getValue("Google")
            assertEquals(BootstrapVerdict.MIXED, google.verdict)
            assertEquals(
                mapOf(
                    "1.2.3.4" to BootstrapVerdict.RESOLVE_FAILED,
                    "127.0.0.2" to BootstrapVerdict.SPOOFED,
                    "8.8.8.8" to BootstrapVerdict.OK,
                ),
                google.addresses.associate { it.ip to it.verdict },
            )
            assertEquals(64500, google.addresses.single { it.ip == "127.0.0.2" }.discoveredAsn)
            assertEquals(BootstrapVerdict.OK, results.getValue("Cloudflare").verdict)
        }

    @Test
    fun matchingAndUnknownAddressesKeepTheUnverifiedAddress() =
        runTest {
            val detector =
                detector(
                    resolver = mapResolver("dns.google" to listOf("2001:4860:4860::8888", "8.8.8.8")),
                    metadata = metadata(),
                    providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169) || org("google")""")),
                )

            val result = detector.checkAll().getValue("Google")

            assertEquals(BootstrapVerdict.MIXED, result.verdict)
            assertEquals(
                mapOf("2001:4860:4860::8888" to BootstrapVerdict.RESOLVE_FAILED, "8.8.8.8" to BootstrapVerdict.OK),
                result.addresses.associate { it.ip to it.verdict },
            )
        }

    @Test
    fun orgSubstringFilterMatches() =
        runTest {
            val detector =
                detector(
                    resolver = mapResolver("cloudflare-dns.com" to listOf("1.1.1.1")),
                    metadata = metadata(),
                    providers =
                        listOf(
                            DohProviderFilter("Cloudflare", "cloudflare-dns.com", """org("cloudflare")"""),
                        ),
                )

            val result = detector.checkAll().getValue("Cloudflare")

            assertEquals(BootstrapVerdict.OK, result.verdict)
        }

    @Test
    fun bootstrapIpMatchesProviderByAsnEvenWhenSubnetRangeIsUnavailable() =
        runTest {
            val detector =
                detector(
                    resolver = mapResolver("dns.google" to listOf("8.8.8.8")),
                    metadata =
                        FakeSubnetMetadataLookup(
                            records =
                                listOf(
                                    SubnetMetadata(
                                        IpRange("8.8.8.0/24"),
                                        asn = 15169,
                                        org = "Google LLC",
                                        country = "US",
                                    ),
                                ),
                            ipToAsn = mapOf("8.8.8.8" to 15169),
                        ),
                    providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169)""")),
                )

            val result = detector.checkAll().getValue("Google")

            assertEquals(BootstrapVerdict.OK, result.verdict)
            assertEquals(15169, result.addresses.single().discoveredAsn)
            assertEquals("Google LLC", result.addresses.single().discoveredOrg)
        }

    @Test
    fun resolveFailureReturnsResolveFailedNotSpoofed() =
        runTest {
            val detector =
                detector(
                    resolver =
                        object : DohBootstrapResolver {
                            override suspend fun resolve(hostname: String): List<String> =
                                throw UnknownHostException(hostname)
                        },
                    metadata = metadata(),
                    providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169)""")),
                )

            val result = detector.checkAll().getValue("Google")

            assertEquals(BootstrapVerdict.RESOLVE_FAILED, result.verdict)
            assertEquals(emptyList<DohBootstrapAddress>(), result.addresses)
        }

    @Test
    fun resolverIoFailureReturnsResolveFailedNotSpoofed() =
        runTest {
            val detector =
                detector(
                    resolver =
                        object : DohBootstrapResolver {
                            override suspend fun resolve(hostname: String): List<String> =
                                throw IOException("network unavailable")
                        },
                    metadata = metadata(),
                    providers = listOf(DohProviderFilter("Google", "dns.google", """as(15169)""")),
                )

            val result = detector.checkAll().getValue("Google")

            assertEquals(BootstrapVerdict.RESOLVE_FAILED, result.verdict)
            assertEquals(emptyList<DohBootstrapAddress>(), result.addresses)
        }

    @Test
    fun parallelChecksAllProviders() =
        runTest {
            val resolved = mutableListOf<String>()
            val detector =
                detector(
                    resolver =
                        object : DohBootstrapResolver {
                            override suspend fun resolve(hostname: String): List<String> {
                                resolved += hostname
                                return listOf("8.8.8.8")
                            }
                        },
                    metadata = metadata(),
                    providers =
                        listOf(
                            DohProviderFilter("Google", "dns.google", """as(15169)"""),
                            DohProviderFilter("Google Alt", "8.8.8.8", """as(15169)"""),
                        ),
                )

            val results = detector.checkAll()

            assertEquals(setOf("Google", "Google Alt"), results.keys)
            assertEquals(listOf("dns.google", "8.8.8.8"), resolved)
        }

    private fun TestScope.detector(
        resolver: DohBootstrapResolver,
        metadata: SubnetMetadataLookup,
        providers: List<DohProviderFilter>,
    ): DohBootstrapSpoofingDetector =
        DohBootstrapSpoofingDetector(
            resolver = resolver,
            metadata = metadata,
            providers = providers,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

    private fun mapResolver(vararg mappings: Pair<String, List<String>>): DohBootstrapResolver {
        val byHost = mappings.toMap()
        return DohBootstrapResolver { hostname -> byHost[hostname].orEmpty() }
    }

    private fun metadata(): SubnetMetadataLookup =
        FakeSubnetMetadataLookup(
            records =
                listOf(
                    SubnetMetadata(IpRange("8.8.8.0/24"), asn = 15169, org = "Google LLC", country = "US"),
                    SubnetMetadata(IpRange("1.1.1.0/24"), asn = 13335, org = "Cloudflare, Inc.", country = "US"),
                    SubnetMetadata(IpRange("1.2.3.0/24"), asn = 12389, org = "Rostelecom", country = "RU"),
                ),
            ipToAsn =
                mapOf(
                    "8.8.8.8" to 15169,
                    "1.1.1.1" to 13335,
                    "1.2.3.4" to 12389,
                ),
            ipToSubnet =
                mapOf(
                    "8.8.8.8" to IpRange("8.8.8.0/24"),
                    "1.1.1.1" to IpRange("1.1.1.0/24"),
                    "1.2.3.4" to IpRange("1.2.3.0/24"),
                ),
        )
}

private const val IoThreadName = "doh-bootstrap-io"
