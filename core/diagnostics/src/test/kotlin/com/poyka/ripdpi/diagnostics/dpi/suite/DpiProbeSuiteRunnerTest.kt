package com.poyka.ripdpi.diagnostics.dpi.suite

import com.poyka.ripdpi.diagnostics.dpi.QuicProbeResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptResult
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.ProbeStats
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramProbeStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestResult
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestVerdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DpiProbeSuiteRunnerTest {
    @Test
    fun dnsIntegrityRunsBeforeReachabilityWhenBothSelected() =
        runTest {
            val calls = mutableListOf<String>()
            val runner =
                runner(
                    probes =
                        FakeSuiteProbes(calls).copy(
                            onDnsIntegrity = {
                                calls += "dns"
                                dnsIntegrityResult(stubIps = setOf("198.18.0.1"))
                            },
                            onDomainReachability = { _, stubIps, _, _ ->
                                calls += "domain:${stubIps.single()}"
                                emptyList()
                            },
                        ),
                )

            runner
                .run(
                    DpiSuiteConfig(
                        selection =
                            setOf(
                                DpiProbeKind.DNS_INTEGRITY,
                                DpiProbeKind.DOMAIN_REACHABILITY,
                            ),
                    ),
                ).toList()

            assertEquals(listOf("dns", "domain:198.18.0.1"), calls)
        }

    @Test
    fun silentStubIpCollectionWhenDnsSkippedButReachabilitySelected() =
        runTest {
            val probes =
                FakeSuiteProbes().copy(
                    onCollectStubIps = { setOf("198.18.0.2") },
                    onDomainReachability = { _, stubIps, _, _ ->
                        assertEquals(setOf("198.18.0.2"), stubIps)
                        emptyList()
                    },
                )

            runner(probes = probes)
                .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.DOMAIN_REACHABILITY)))
                .toList()

            assertEquals(1, probes.collectStubIpsCalls)
        }

    @Test
    fun tcp16OnlyStartsWithoutDnsPreview() =
        runTest {
            val probes = FakeSuiteProbes().copy(onCollectStubIps = { error("TCP targets have fixed addresses") })
            val results =
                runner(probes = probes)
                    .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.TCP16)))
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .toList()

            assertTrue(results.single().result is DpiSuiteProbeResult.Tcp16)
        }

    @Test
    fun timedOutDnsPreviewLeavesDomainProbeAvailable() =
        runTest {
            val probes =
                FakeSuiteProbes().copy(
                    onCollectStubIps = { awaitCancellation() },
                    onDomainReachability = { _, stubIps, _, _ ->
                        assertTrue(stubIps.isEmpty())
                        emptyList()
                    },
                )
            val results =
                runner(probes = probes)
                    .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.DOMAIN_REACHABILITY)))
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .toList()

            assertTrue(results.single().result is DpiSuiteProbeResult.DomainReachability)
            assertEquals(5_000L, testScheduler.currentTime)
        }

    @Test
    fun whitelistSniWithoutTcp16ReportsMissingPrerequisite() =
        runTest {
            val results =
                runner()
                    .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.WHITELIST_SNI)))
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .toList()

            assertEquals(
                DpiSuiteProbeResult.Skipped(DpiProbeKind.WHITELIST_SNI, DpiSuiteSkipReason.PREREQUISITE_NOT_SELECTED),
                results.single().result,
            )
        }

    @Test
    fun whitelistSniWithNoTcp16MeasurementsReportsUnavailablePrerequisite() =
        runTest {
            val results =
                runner()
                    .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.TCP16, DpiProbeKind.WHITELIST_SNI)))
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .toList()

            assertEquals(
                DpiSuiteProbeResult.Skipped(DpiProbeKind.WHITELIST_SNI, DpiSuiteSkipReason.PREREQUISITE_UNAVAILABLE),
                results.last().result,
            )
        }

    @Test
    fun cancellationPropagatesToAllInflightProbes() =
        runTest {
            val probes =
                FakeSuiteProbes().copy(
                    onDnsAvailability = {
                        try {
                            delay(Long.MAX_VALUE)
                            emptyList()
                        } catch (error: CancellationException) {
                            probesCancelled += DpiProbeKind.DNS_AVAILABILITY
                            throw error
                        }
                    },
                    onTelegram = {
                        try {
                            delay(Long.MAX_VALUE)
                            telegramResult()
                        } catch (error: CancellationException) {
                            probesCancelled += DpiProbeKind.TELEGRAM
                            throw error
                        }
                    },
                )
            val job =
                launch {
                    runner(probes = probes)
                        .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.DNS_AVAILABILITY, DpiProbeKind.TELEGRAM)))
                        .toList()
                }

            delay(100)
            job.cancel()
            job.join()

            assertEquals(setOf(DpiProbeKind.DNS_AVAILABILITY, DpiProbeKind.TELEGRAM), probesCancelled)
        }

    @Test
    fun customDomainsOverrideBundledAssetsForThisRun() =
        runTest {
            val probes =
                FakeSuiteProbes().copy(
                    onDnsIntegrity = { domains ->
                        assertEquals(listOf("foo.example"), domains)
                        dnsIntegrityResult()
                    },
                )

            runner(probes = probes, domains = listOf("bundled.example"))
                .run(
                    DpiSuiteConfig(
                        selection = setOf(DpiProbeKind.DNS_INTEGRITY),
                        customTargets = DpiSuiteTargets.fromEntries(listOf("foo.example")),
                    ),
                ).toList()
        }

    @Test
    fun emitsProgressEventsAroundEachSelectedProbe() =
        runTest {
            val events =
                runner()
                    .run(DpiSuiteConfig(selection = setOf(DpiProbeKind.DNS_AVAILABILITY)))
                    .toList()

            assertEquals(
                listOf(
                    DpiSuiteEvent.ProbeProgress(DpiProbeKind.DNS_AVAILABILITY, completed = 0, total = 1),
                    DpiSuiteEvent.ProbeProgress(DpiProbeKind.DNS_AVAILABILITY, completed = 1, total = 1),
                ),
                events.filterIsInstance<DpiSuiteEvent.ProbeProgress>(),
            )
        }

    @Test
    fun passesConfiguredConcurrencyToReachabilityAndTcp16Probes() =
        runTest {
            val observedConcurrency = mutableListOf<Int>()
            val probes =
                FakeSuiteProbes().copy(
                    onDomainReachability = { _, _, concurrency, _ ->
                        observedConcurrency += concurrency
                        emptyList()
                    },
                    onTcp16 = { _, concurrency, _ ->
                        observedConcurrency += concurrency
                        emptyList()
                    },
                )

            runner(probes = probes)
                .run(
                    DpiSuiteConfig(
                        selection = setOf(DpiProbeKind.DOMAIN_REACHABILITY, DpiProbeKind.TCP16),
                        concurrency = 7,
                    ),
                ).toList()

            assertEquals(listOf(7, 7), observedConcurrency)
        }

    @Test
    fun passesRandomHostnameFlagToReachabilityAndTcp16Probes() =
        runTest {
            val observed = mutableListOf<Boolean>()
            val probes =
                FakeSuiteProbes().copy(
                    onDomainReachability = { _, _, _, randomHostname ->
                        observed += randomHostname
                        emptyList()
                    },
                    onTcp16 = { _, _, randomHostname ->
                        observed += randomHostname
                        emptyList()
                    },
                )

            runner(probes = probes)
                .run(
                    DpiSuiteConfig(
                        selection = setOf(DpiProbeKind.DOMAIN_REACHABILITY, DpiProbeKind.TCP16),
                        randomHostname = true,
                    ),
                ).toList()

            assertEquals(listOf(true, true), observed)
        }

    @Test
    fun quicH3ProbeUsesSelectedDomainsAndConcurrency() =
        runTest {
            val probes =
                FakeSuiteProbes().copy(
                    onQuicH3 = { domains, concurrency ->
                        assertEquals(listOf("h3.example"), domains)
                        assertEquals(8, concurrency)
                        emptyList()
                    },
                )

            runner(probes = probes)
                .run(
                    DpiSuiteConfig(
                        selection = setOf(DpiProbeKind.QUIC_H3),
                        customTargets = DpiSuiteTargets.fromEntries(listOf("h3.example")),
                        concurrency = 8,
                    ),
                ).toList()
        }

    @Test
    fun ipv6CustomTargetRunsQuicAndSkipsDnsWithoutBundledFallback() =
        runTest {
            val probes =
                FakeSuiteProbes().copy(
                    onQuicH3 = { targets, _ ->
                        assertEquals(listOf("2001:db8::1"), targets)
                        emptyList()
                    },
                )
            val results =
                runner(probes = probes)
                    .run(
                        DpiSuiteConfig(
                            selection = setOf(DpiProbeKind.QUIC_H3, DpiProbeKind.DNS_INTEGRITY),
                            customTargets = DpiSuiteTargets.fromEntries(listOf("2001:db8::1")),
                        ),
                    ).toList()
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .map { it.result }
            assertEquals(
                listOf(
                    DpiSuiteProbeResult.Skipped(
                        DpiProbeKind.DNS_INTEGRITY,
                        DpiSuiteSkipReason.NO_VALID_TARGETS,
                    ),
                    DpiSuiteProbeResult.QuicH3(emptyList()),
                ),
                results,
            )
        }

    @Test
    fun explicitInvalidQuicTargetsDoNotFallBackToBundledDomains() =
        runTest {
            val results =
                runner()
                    .run(
                        DpiSuiteConfig(
                            selection = setOf(DpiProbeKind.QUIC_H3),
                            customTargets = DpiSuiteTargets.fromEntries(listOf("foo_bar.example")),
                        ),
                    ).toList()
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .map { it.result }
            assertEquals(
                listOf(
                    DpiSuiteProbeResult.Skipped(DpiProbeKind.QUIC_H3, DpiSuiteSkipReason.NO_VALID_TARGETS),
                ),
                results,
            )
        }

    @Test
    fun quicProbeReportsTargetsBeyondTheRunLimit() =
        runTest {
            val supplied = List(130) { index -> "quic$index.example" }
            val probes =
                FakeSuiteProbes().copy(
                    onQuicH3 = { admitted, _ ->
                        assertEquals(supplied.take(128), admitted)
                        emptyList()
                    },
                )
            val result =
                runner(probes = probes)
                    .run(
                        DpiSuiteConfig(
                            selection = setOf(DpiProbeKind.QUIC_H3),
                            customTargets = DpiSuiteTargets.fromEntries(supplied),
                        ),
                    ).toList()
                    .filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .single()
                    .result as DpiSuiteProbeResult.QuicH3

            assertEquals(2, result.skippedTargetCount)
        }

    @Test
    fun quicH3ProbeCapsSuiteConcurrencyAtEight() =
        runTest {
            val observedConcurrency = mutableListOf<Int>()
            val probes =
                FakeSuiteProbes().copy(
                    onQuicH3 = { _, concurrency ->
                        observedConcurrency += concurrency
                        emptyList()
                    },
                )

            runner(probes = probes)
                .run(
                    DpiSuiteConfig(
                        selection = setOf(DpiProbeKind.QUIC_H3),
                        concurrency = 100,
                    ),
                ).toList()

            assertEquals(listOf(8), observedConcurrency)
        }

    @Test
    fun echAcceptanceAndOrdinaryDnsFailureRemainIndependent() =
        runTest {
            val observedConcurrency = mutableListOf<Int>()
            val probes =
                FakeSuiteProbes().copy(
                    onDomainReachability = { _, _, _, _ ->
                        listOf(
                            DomainReachabilityResult(
                                domain = "cloudflare.com",
                                resolvedIps = emptyList(),
                                tls13 = AttemptResult(AttemptStatus.ERROR),
                                tls12 = AttemptResult(AttemptStatus.ERROR),
                                http = AttemptResult(AttemptStatus.ERROR),
                                verdict = DomainVerdict.DNS_FAIL,
                            ),
                        )
                    },
                    onEchReadiness = { targets, concurrency ->
                        assertEquals(listOf("cloudflare.com"), targets)
                        observedConcurrency += concurrency
                        listOf(
                            EchProbeResult(
                                target = "cloudflare.com",
                                verdict = EchProbeVerdict.ECH_OK,
                                httpsRrFetched = true,
                                echConfigBytesB64 = "AQID",
                                tlsLatencyMs = 32,
                                negotiatedEch = true,
                                errorDetail = null,
                            ),
                        )
                    },
                )

            val results =
                runner(
                    probes = probes,
                    domains = listOf("cloudflare.com"),
                    echTargets = listOf("cloudflare.com"),
                ).run(
                    DpiSuiteConfig(
                        selection = setOf(DpiProbeKind.DOMAIN_REACHABILITY, DpiProbeKind.ECH_READINESS),
                        concurrency = 16,
                    ),
                ).filterIsInstance<DpiSuiteEvent.ProbeCompleted>()
                    .toList()
                    .map { event -> event.result }

            assertEquals(listOf(4), observedConcurrency)
            val ordinary =
                results
                    .filterIsInstance<DpiSuiteProbeResult.DomainReachability>()
                    .single()
                    .results
                    .single()
            val ech =
                results
                    .filterIsInstance<DpiSuiteProbeResult.EchReadiness>()
                    .single()
                    .results
                    .single()
            assertEquals(DomainVerdict.DNS_FAIL, ordinary.verdict)
            assertEquals(EchProbeVerdict.ECH_OK, ech.verdict)
        }

    private fun runner(
        probes: FakeSuiteProbes = FakeSuiteProbes(),
        domains: List<String> = listOf("example.com"),
        tcp16Targets: List<Tcp16Target> = listOf(tcp16Target()),
        echTargets: List<String> = listOf("cloudflare.com"),
    ): DpiProbeSuiteRunner =
        DpiProbeSuiteRunner(
            targetsProvider = { DpiSuiteTargets.fromEntries(domains) },
            tcp16TargetsProvider = { tcp16Targets },
            echTargetsProvider = { echTargets },
            probes = probes,
        )

    private class FakeSuiteProbes(
        private val calls: MutableList<String> = mutableListOf(),
        private val onDnsIntegrity: suspend (List<String>) -> DnsIntegrityResult = { dnsIntegrityResult() },
        private val onCollectStubIps: suspend (List<String>) -> Set<String> = { emptySet() },
        private val onDnsAvailability: suspend () -> List<DnsServerResult> = { emptyList() },
        private val onDomainReachability: suspend (
            List<String>,
            Set<String>,
            Int,
            Boolean,
        ) -> List<DomainReachabilityResult> = { _, _, _, _ -> emptyList() },
        private val onTcp16: suspend (
            List<Tcp16Target>,
            Int,
            Boolean,
        ) -> List<Tcp16ProbeResult> = { _, _, _ -> emptyList() },
        private val onAllowlist: suspend (List<Tcp16ProbeResult>) -> Map<String, AllowlistSniResult> = { emptyMap() },
        private val onTelegram: suspend () -> TelegramTestResult = { telegramResult() },
        private val onQuicH3: suspend (List<String>, Int) -> List<QuicProbeResult> = { _, _ -> emptyList() },
        private val onEchReadiness: suspend (List<String>, Int) -> List<EchProbeResult> =
            { _, _ -> emptyList() },
    ) : DpiSuiteProbes {
        var collectStubIpsCalls = 0
        var allowlistCalls = 0

        override suspend fun checkDnsIntegrity(domains: List<String>): DnsIntegrityResult = onDnsIntegrity(domains)

        override suspend fun collectStubIps(domains: List<String>): Set<String> {
            collectStubIpsCalls += 1
            return onCollectStubIps(domains)
        }

        override suspend fun runDnsAvailability(): List<DnsServerResult> = onDnsAvailability()

        override suspend fun runDomainReachability(
            domains: List<String>,
            stubIps: Set<String>,
            concurrency: Int,
            randomHostname: Boolean,
        ): List<DomainReachabilityResult> = onDomainReachability(domains, stubIps, concurrency, randomHostname)

        override suspend fun runTcp16(
            targets: List<Tcp16Target>,
            concurrency: Int,
            randomHostname: Boolean,
        ): List<Tcp16ProbeResult> = onTcp16(targets, concurrency, randomHostname)

        override suspend fun findAllowlistSni(results: List<Tcp16ProbeResult>): Map<String, AllowlistSniResult> {
            allowlistCalls += 1
            calls += "allowlist"
            return onAllowlist(results)
        }

        override suspend fun runTelegram(): TelegramTestResult = onTelegram()

        override suspend fun runQuicH3(
            targets: List<String>,
            concurrency: Int,
        ): List<QuicProbeResult> = onQuicH3(targets, concurrency)

        override suspend fun runEchReadiness(
            targets: List<String>,
            concurrency: Int,
        ): List<EchProbeResult> = onEchReadiness(targets, concurrency)

        fun copy(
            onDnsIntegrity: suspend (List<String>) -> DnsIntegrityResult = this.onDnsIntegrity,
            onCollectStubIps: suspend (List<String>) -> Set<String> = this.onCollectStubIps,
            onDnsAvailability: suspend () -> List<DnsServerResult> = this.onDnsAvailability,
            onDomainReachability: suspend (List<String>, Set<String>, Int, Boolean) -> List<DomainReachabilityResult> =
                this.onDomainReachability,
            onTcp16: suspend (List<Tcp16Target>, Int, Boolean) -> List<Tcp16ProbeResult> = this.onTcp16,
            onAllowlist: suspend (List<Tcp16ProbeResult>) -> Map<String, AllowlistSniResult> = this.onAllowlist,
            onTelegram: suspend () -> TelegramTestResult = this.onTelegram,
            onQuicH3: suspend (List<String>, Int) -> List<QuicProbeResult> = this.onQuicH3,
            onEchReadiness: suspend (List<String>, Int) -> List<EchProbeResult> =
                this.onEchReadiness,
        ): FakeSuiteProbes =
            FakeSuiteProbes(
                calls = calls,
                onDnsIntegrity = onDnsIntegrity,
                onCollectStubIps = onCollectStubIps,
                onDnsAvailability = onDnsAvailability,
                onDomainReachability = onDomainReachability,
                onTcp16 = onTcp16,
                onAllowlist = onAllowlist,
                onTelegram = onTelegram,
                onQuicH3 = onQuicH3,
                onEchReadiness = onEchReadiness,
            )
    }

    private companion object {
        val probesCancelled = mutableSetOf<DpiProbeKind>()

        fun dnsIntegrityResult(stubIps: Set<String> = emptySet()): DnsIntegrityResult =
            DnsIntegrityResult(
                domains = emptyList(),
                stubIps = stubIps,
                dohBlocked = 0,
            )

        fun telegramResult(): TelegramTestResult =
            TelegramTestResult(
                verdict = TelegramTestVerdict.OK,
                download = ProbeStats(TelegramProbeStatus.OK, 100, 10, 10_000, 100),
                upload = ProbeStats(TelegramProbeStatus.OK, 100, 10, 10_000, 100),
                dcResults = emptyList(),
            )

        fun tcp16Target(): Tcp16Target =
            Tcp16Target(
                id = "target",
                asn = "AS1",
                provider = "provider",
                ip = "1.1.1.1",
                port = 443,
                sni = null,
            )
    }
}
