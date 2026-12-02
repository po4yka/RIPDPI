package com.poyka.ripdpi.diagnostics.dpi.subnet

import com.poyka.ripdpi.diagnostics.dpi.reach.elapsedMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class Ipv4WhitelistedSubnetDiscovererTest {
    @Test
    fun samplesDefaultRouteWithoutOverflowAndKeepsPointToPointHosts() =
        runTest {
            temp.create()
            val cache = SubnetsCache(temp.newFile("boundary-cache.json"))
            cache.save(
                listOf("0.0.0.0/0", "192.0.2.0/31", "192.0.2.7/32").map {
                    CachedWhitelistSubnet("test", 1, it)
                },
            )
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns = emptyList(),
                    ripeStat = RecordingRipeStatSource(),
                    cache = cache,
                    aliveProbe = FakeSubnetAliveProbe(setOf("192.0.2.0", "192.0.2.1", "192.0.2.7")),
                    random = Random(1),
                )
            val results = discoverer.checkCachedSubnets(WhitelistedSubnetConfig(subnetSampleSize = 3)).toList()
            assertEquals(listOf(3, 2, 1), results.map { it.result.aliveSampled })
            assertEquals(2, results[1].result.tcpReachableCount)
            assertEquals(1, results[2].result.tcpReachableCount)
        }

    private val temp = TemporaryFolder()

    @Test
    fun cacheFetchesConfiguredAsnsAndPersistsOnly24Prefixes() =
        runTest {
            temp.create()
            val ripe =
                RecordingRipeStatSource(
                    13238 to listOf("203.0.113.0/24", "198.51.100.0/22"),
                    28709 to listOf("192.0.2.0/24"),
                )
            val cache = SubnetsCache(temp.newFile("whitelisted_subnets_cache.json"))
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns =
                        listOf(
                            WhitelistAsn("Yandex", 13238),
                            WhitelistAsn("VK", 28709),
                        ),
                    ripeStat = ripe,
                    cache = cache,
                    aliveProbe = FakeSubnetAliveProbe(emptySet()),
                )

            val progress = discoverer.cacheSubnets(WhitelistedSubnetConfig(only24Prefix = true)).toList()

            assertEquals(listOf(13238, 28709), ripe.requestedAsns)
            assertEquals(listOf("203.0.113.0/24"), progress.first().cachedCidrs)
            assertEquals(listOf("192.0.2.0/24"), progress.last().cachedCidrs)
            assertEquals(
                listOf(
                    CachedWhitelistSubnet("Yandex", 13238, "203.0.113.0/24"),
                    CachedWhitelistSubnet("VK", 28709, "192.0.2.0/24"),
                ),
                cache.load(),
            )
        }

    @Test
    fun failedCacheRunKeepsThePreviousCompleteCache() =
        runTest {
            temp.create()
            val cache = SubnetsCache(temp.newFile("cache.json"))
            val previous =
                listOf(
                    CachedWhitelistSubnet("Yandex", 13238, "203.0.113.0/24"),
                    CachedWhitelistSubnet("VK", 28709, "192.0.2.0/24"),
                )
            cache.save(previous)
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns = listOf(WhitelistAsn("Yandex", 13238), WhitelistAsn("VK", 28709)),
                    ripeStat =
                        RipeStatPrefixSource { asn ->
                            if (asn == 28709) throw java.io.IOException("RIPE Stat rate limited for AS$asn")
                            listOf("198.51.100.0/24")
                        },
                    cache = cache,
                    aliveProbe = FakeSubnetAliveProbe(emptySet()),
                )

            val failure = runCatching { discoverer.cacheSubnets().toList() }.exceptionOrNull()

            assertTrue(failure is java.io.IOException)
            assertEquals(previous, cache.load())
        }

    @Test
    fun corruptCacheFileLoadsAsEmptyAndIsRemoved() {
        temp.create()
        val file = temp.newFile("cache.json")
        file.writeText("[{\"provider\":\"VK\",\"asn\":28709,\"ci")
        val cache = SubnetsCache(file)

        assertEquals(emptyList<CachedWhitelistSubnet>(), cache.load())
        assertFalse(file.exists())
    }

    @Test
    fun timeoutAfterTcpConnectCountsAsTlsFailure() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val release = CountDownLatch(1)
            val acceptor =
                Thread {
                    runCatching { server.accept().use { release.await(3, TimeUnit.SECONDS) } }
                }.apply { start() }
            try {
                val startedAt = System.nanoTime()
                val result =
                    kotlinx.coroutines.runBlocking {
                        OkHttpSubnetAliveProbe().probe("127.0.0.1:${server.localPort}", timeoutMs = 300)
                    }

                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                assertEquals(SubnetAliveProbeResult.TlsFailure, result)
                assertTrue("probe took $elapsedMs ms", elapsedMs < 3_000)
            } finally {
                release.countDown()
                acceptor.join(1_000)
            }
        }
    }

    @Test
    fun sampledAddressesOfOneSubnetAreProbedConcurrently() =
        runTest {
            temp.create()
            val cache = SubnetsCache(temp.newFile("cache.json"))
            cache.save(listOf(CachedWhitelistSubnet("VK", 28709, "192.0.2.0/27")))
            val inFlight = AtomicInteger()
            val maxInFlight = AtomicInteger()
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns = emptyList(),
                    ripeStat = RecordingRipeStatSource(),
                    cache = cache,
                    aliveProbe =
                        object : SubnetAliveProbe {
                            override suspend fun probe(
                                ip: String,
                                timeoutMs: Long,
                            ): SubnetAliveProbeResult {
                                maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
                                delay(50)
                                inFlight.decrementAndGet()
                                return SubnetAliveProbeResult.Unreachable
                            }
                        },
                )

            val result =
                discoverer
                    .checkCachedSubnets(WhitelistedSubnetConfig(subnetSampleSize = 25))
                    .toList()
                    .single()
                    .result

            assertEquals(25, result.aliveSampled)
            assertTrue("max in flight ${maxInFlight.get()}", maxInFlight.get() > 1)
        }

    @Test
    fun checkCachedSubnetsCountsObservedLayers() =
        runTest {
            temp.create()
            val cache = SubnetsCache(temp.newFile("cache.json"))
            cache.save(listOf(CachedWhitelistSubnet("Yandex", 13238, "203.0.113.0/29")))
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns = emptyList(),
                    ripeStat = RecordingRipeStatSource(),
                    cache = cache,
                    aliveProbe =
                        SubnetAliveProbe { ip, _ ->
                            when (ip) {
                                "203.0.113.1", "203.0.113.2" -> SubnetAliveProbeResult.HttpsSuccess
                                "203.0.113.3" -> SubnetAliveProbeResult.HttpsOtherResponse
                                "203.0.113.4" -> SubnetAliveProbeResult.TlsFailure
                                "203.0.113.5" -> SubnetAliveProbeResult.TcpConnected
                                else -> SubnetAliveProbeResult.Unreachable
                            }
                        },
                    random = Random(1),
                )

            val progress =
                discoverer
                    .checkCachedSubnets(
                        WhitelistedSubnetConfig(
                            subnetSampleSize = 6,
                        ),
                    ).toList()

            assertEquals(1, progress.size)
            assertEquals(2, progress.single().result.httpsSuccessCount)
            assertEquals(3, progress.single().result.httpsResponseCount)
            assertEquals(1, progress.single().result.tlsFailureCount)
            assertEquals(5, progress.single().result.tcpReachableCount)
            assertEquals(6, progress.single().result.aliveSampled)
        }

    @Test
    fun csvCountsTlsFailuresWithoutInferringAWhitelist() =
        runTest {
            temp.create()
            val cache = SubnetsCache(temp.newFile("cache.json"))
            cache.save(listOf(CachedWhitelistSubnet("VK", 28709, "192.0.2.0/29")))
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns = emptyList(),
                    ripeStat = RecordingRipeStatSource(),
                    cache = cache,
                    aliveProbe =
                        FakeSubnetAliveProbe(
                            aliveIps = emptySet(),
                            tlsFailures = setOf("192.0.2.1", "192.0.2.2", "192.0.2.3"),
                        ),
                    random = Random(2),
                )

            val result =
                discoverer
                    .checkCachedSubnets(
                        WhitelistedSubnetConfig(
                            subnetSampleSize = 25,
                        ),
                    ).toList()
                    .single()
                    .result

            assertEquals(0, result.httpsResponseCount)
            assertEquals(0, result.httpsSuccessCount)
            assertEquals(3, result.tcpReachableCount)
            assertEquals(
                "provider,cidr,alive_count,whitelisted,asn,sampled_count," +
                    "https_response_count,tls_failure_count,https_success_count\n" +
                    "VK,192.0.2.0/29,3,,28709,6,0,3,0\n",
                listOf(result).toWhitelistedSubnetCsv(),
            )
        }

    @Test
    fun cancellationKeepsAlreadyEmittedPartialResults() =
        runTest {
            temp.create()
            val cache = SubnetsCache(temp.newFile("cache.json"))
            cache.save(
                listOf(
                    CachedWhitelistSubnet("Yandex", 13238, "203.0.113.0/29"),
                    CachedWhitelistSubnet("VK", 28709, "192.0.2.0/29"),
                ),
            )
            val discoverer =
                Ipv4WhitelistedSubnetDiscoverer(
                    asns = emptyList(),
                    ripeStat = RecordingRipeStatSource(),
                    cache = cache,
                    aliveProbe = FakeSubnetAliveProbe(aliveIps = setOf("203.0.113.1", "192.0.2.1")),
                    random = Random(1),
                )
            val observed = mutableListOf<SubnetCheckProgress>()

            try {
                discoverer
                    .checkCachedSubnets(
                        WhitelistedSubnetConfig(
                            subnetSampleSize = 6,
                        ),
                    ).collect { progress ->
                        observed += progress
                        throw CancellationException("stop after first subnet")
                    }
            } catch (_: CancellationException) {
                // Expected: caller cancellation should not erase already observed progress.
            }

            assertEquals(1, observed.size)
            assertEquals("203.0.113.0/29", observed.single().result.cidr)
            assertEquals(1, observed.single().result.httpsResponseCount)
        }

    @Test
    fun cacheAndCheckWorkRunOffTheCollectorThread() =
        runTest {
            temp.create()
            val collector = Executors.newSingleThreadExecutor { task -> Thread(task, CollectorThreadName) }
            try {
                val threads = Collections.synchronizedList(mutableListOf<String>())
                val discoverer =
                    Ipv4WhitelistedSubnetDiscoverer(
                        asns = listOf(WhitelistAsn("VK", 28709)),
                        ripeStat =
                            RipeStatPrefixSource {
                                threads += Thread.currentThread().name
                                listOf("192.0.2.0/24")
                            },
                        cache = SubnetsCache(temp.newFile("cache.json")),
                        aliveProbe =
                            object : SubnetAliveProbe {
                                override suspend fun probe(
                                    ip: String,
                                    timeoutMs: Long,
                                ): SubnetAliveProbeResult {
                                    threads += Thread.currentThread().name
                                    return SubnetAliveProbeResult.Unreachable
                                }
                            },
                    )

                withContext(collector.asCoroutineDispatcher()) {
                    discoverer.cacheSubnets().toList()
                    discoverer.checkCachedSubnets(WhitelistedSubnetConfig(subnetSampleSize = 2)).toList()
                }

                assertEquals(3, threads.size)
                assertTrue(threads.toString(), threads.none { name -> name.startsWith(CollectorThreadName) })
            } finally {
                collector.shutdown()
            }
        }

    private class RecordingRipeStatSource(
        private vararg val responses: Pair<Int, List<String>>,
    ) : RipeStatPrefixSource {
        val requestedAsns = mutableListOf<Int>()

        override suspend fun announcedPrefixes(asn: Int): List<String> {
            requestedAsns += asn
            return responses.toMap().getValue(asn)
        }
    }

    private class FakeSubnetAliveProbe(
        private val aliveIps: Set<String>,
        private val tlsFailures: Set<String> = emptySet(),
    ) : SubnetAliveProbe {
        override suspend fun probe(
            ip: String,
            timeoutMs: Long,
        ): SubnetAliveProbeResult =
            when (ip) {
                in aliveIps -> SubnetAliveProbeResult.HttpsSuccess
                in tlsFailures -> SubnetAliveProbeResult.TlsFailure
                else -> SubnetAliveProbeResult.Unreachable
            }
    }

    private companion object {
        const val CollectorThreadName = "subnet-collector"
    }
}
