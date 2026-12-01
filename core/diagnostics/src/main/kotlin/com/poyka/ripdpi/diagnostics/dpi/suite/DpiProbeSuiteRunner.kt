package com.poyka.ripdpi.diagnostics.dpi.suite

import com.poyka.ripdpi.diagnostics.dpi.QuicProbeResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Target
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Transport
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

fun interface DpiSuiteTargetsProvider {
    suspend fun loadTargets(): DpiSuiteTargets
}

fun interface DpiSuiteTcp16TargetsProvider {
    suspend fun loadTargets(): List<Tcp16Target>
}

fun interface DpiSuiteEchTargetsProvider {
    suspend fun loadTargets(): List<String>
}

interface DpiSuiteProbes {
    suspend fun checkDnsIntegrity(domains: List<String>): DnsIntegrityResult

    suspend fun collectStubIps(domains: List<String>): Set<String>

    suspend fun runDnsAvailability(): List<DnsServerResult>

    suspend fun runDomainReachability(
        domains: List<String>,
        stubIps: Set<String>,
        concurrency: Int,
        randomHostname: Boolean,
    ): List<DomainReachabilityResult>

    suspend fun runTcp16(
        targets: List<Tcp16Target>,
        concurrency: Int,
        randomHostname: Boolean,
    ): List<Tcp16ProbeResult>

    suspend fun findAllowlistSni(results: List<Tcp16ProbeResult>): Map<String, AllowlistSniResult>

    suspend fun runTelegram(): TelegramTestResult

    suspend fun runQuicH3(
        targets: List<String>,
        concurrency: Int,
    ): List<QuicProbeResult>

    suspend fun runEchReadiness(
        targets: List<String>,
        concurrency: Int,
    ): List<EchProbeResult>
}

class DpiProbeSuiteRunner(
    private val targetsProvider: DpiSuiteTargetsProvider,
    private val tcp16TargetsProvider: DpiSuiteTcp16TargetsProvider,
    private val echTargetsProvider: DpiSuiteEchTargetsProvider,
    private val probes: DpiSuiteProbes,
) {
    fun run(config: DpiSuiteConfig): Flow<DpiSuiteEvent> =
        channelFlow {
            val targets = config.customTargets ?: targetsProvider.loadTargets()
            val domains = targets.domains
            val results = mutableListOf<DpiSuiteProbeResult>()
            val resultsMutex = Mutex()

            suspend fun record(
                kind: DpiProbeKind,
                result: DpiSuiteProbeResult,
            ) {
                resultsMutex.withLock {
                    results += result
                }
                send(DpiSuiteEvent.ProbeCompleted(kind = kind, result = result))
            }

            suspend fun runProbe(
                kind: DpiProbeKind,
                block: suspend () -> DpiSuiteProbeResult,
            ): DpiSuiteProbeResult {
                send(DpiSuiteEvent.ProbeStarted(kind))
                send(
                    DpiSuiteEvent.ProbeProgress(
                        kind = kind,
                        completed = 0,
                        total = ProbeProgressTotal,
                    ),
                )
                val result =
                    runCatching {
                        block()
                    }.getOrElse { error ->
                        error.throwIfCancellation()
                        DpiSuiteProbeResult.Failed(
                            kind = kind,
                            error = error.message ?: error.javaClass.simpleName,
                        )
                    }
                send(
                    DpiSuiteEvent.ProbeProgress(
                        kind = kind,
                        completed = ProbeProgressTotal,
                        total = ProbeProgressTotal,
                    ),
                )
                record(kind, result)
                return result
            }

            coroutineScope {
                var stubIps = emptySet<String>()
                if (DpiProbeKind.DNS_INTEGRITY in config.selection) {
                    val result =
                        runProbe(DpiProbeKind.DNS_INTEGRITY) {
                            if (domains.isEmpty()) {
                                noValidTargets(DpiProbeKind.DNS_INTEGRITY)
                            } else {
                                DpiSuiteProbeResult.DnsIntegrity(probes.checkDnsIntegrity(domains))
                            }
                        }
                    if (result is DpiSuiteProbeResult.DnsIntegrity) {
                        stubIps = result.result.stubIps
                    }
                } else if (domains.isNotEmpty() && DpiProbeKind.DOMAIN_REACHABILITY in config.selection) {
                    stubIps = collectStubIpsSilently(domains)
                }

                val asyncRuns =
                    buildList {
                        if (DpiProbeKind.DNS_AVAILABILITY in config.selection) {
                            add(
                                async {
                                    runProbe(DpiProbeKind.DNS_AVAILABILITY) {
                                        DpiSuiteProbeResult.DnsAvailability(probes.runDnsAvailability())
                                    }
                                },
                            )
                        }
                        if (DpiProbeKind.TELEGRAM in config.selection) {
                            add(
                                async {
                                    runProbe(DpiProbeKind.TELEGRAM) {
                                        DpiSuiteProbeResult.Telegram(probes.runTelegram())
                                    }
                                },
                            )
                        }
                        if (DpiProbeKind.QUIC_H3 in config.selection) {
                            add(
                                async {
                                    runProbe(DpiProbeKind.QUIC_H3) {
                                        runQuicTemplates(targets.quic, config.concurrency)
                                    }
                                },
                            )
                        }
                        if (config.selection.any { it in SequentialProbeKinds }) {
                            add(
                                async {
                                    runSequentialDiagnostics(
                                        selection = config.selection,
                                        domains = domains,
                                        stubIps = stubIps,
                                        concurrency = config.concurrency.coerceAtLeast(1),
                                        randomHostname = config.randomHostname,
                                        runProbe = ::runProbe,
                                    )
                                },
                            )
                        }
                    }
                asyncRuns.awaitAll()
            }

            val aggregate =
                resultsMutex.withLock {
                    DpiSuiteVerdictAggregator.aggregate(results.toList())
                }
            send(DpiSuiteEvent.SuiteCompleted(aggregate))
        }

    private suspend fun runQuicTemplates(
        targets: List<String>,
        concurrency: Int,
    ): DpiSuiteProbeResult {
        if (targets.isEmpty()) return noValidTargets(DpiProbeKind.QUIC_H3)
        val admitted = targets.take(QuicH3MaxTargets)
        val results = probes.runQuicH3(admitted, concurrency.coerceIn(MinProbeConcurrency, QuicH3MaxConcurrency))
        return DpiSuiteProbeResult.QuicH3(results, skippedTargetCount = targets.size - admitted.size)
    }

    private suspend fun collectStubIpsSilently(domains: List<String>): Set<String> =
        runCatching {
            withTimeoutOrNull(SilentStubIpTimeoutMs) { probes.collectStubIps(domains) }.orEmpty()
        }.getOrElse { error ->
            error.throwIfCancellation()
            emptySet()
        }

    private suspend fun runSequentialDiagnostics(
        selection: Set<DpiProbeKind>,
        domains: List<String>,
        stubIps: Set<String>,
        concurrency: Int,
        randomHostname: Boolean,
        runProbe: suspend (DpiProbeKind, suspend () -> DpiSuiteProbeResult) -> DpiSuiteProbeResult,
    ) {
        if (DpiProbeKind.DOMAIN_REACHABILITY in selection) {
            runProbe(DpiProbeKind.DOMAIN_REACHABILITY) {
                if (domains.isEmpty()) {
                    noValidTargets(DpiProbeKind.DOMAIN_REACHABILITY)
                } else {
                    DpiSuiteProbeResult.DomainReachability(
                        probes.runDomainReachability(
                            domains = domains,
                            stubIps = stubIps,
                            concurrency = concurrency,
                            randomHostname = randomHostname,
                        ),
                    )
                }
            }
        }

        if (DpiProbeKind.ECH_READINESS in selection) {
            runProbe(DpiProbeKind.ECH_READINESS) {
                DpiSuiteProbeResult.EchReadiness(
                    probes.runEchReadiness(
                        targets = echTargetsProvider.loadTargets(),
                        concurrency = concurrency.coerceIn(MinProbeConcurrency, EchReadinessMaxConcurrency),
                    ),
                )
            }
        }

        var tcp16Results = emptyList<Tcp16ProbeResult>()
        if (DpiProbeKind.TCP16 in selection) {
            val result =
                runProbe(DpiProbeKind.TCP16) {
                    DpiSuiteProbeResult.Tcp16(
                        probes.runTcp16(
                            targets = tcp16TargetsProvider.loadTargets(),
                            concurrency = concurrency,
                            randomHostname = randomHostname,
                        ),
                    )
                }
            if (result is DpiSuiteProbeResult.Tcp16) {
                tcp16Results = result.results
            }
        }

        if (DpiProbeKind.WHITELIST_SNI in selection) {
            runProbe(DpiProbeKind.WHITELIST_SNI) {
                val reason =
                    when {
                        DpiProbeKind.TCP16 !in selection -> {
                            DpiSuiteSkipReason.PREREQUISITE_NOT_SELECTED
                        }

                        tcp16Results.any { it.canCompareSni } -> {
                            null
                        }

                        tcp16Results.any { it.verdict == Tcp16Verdict.OK && it.transport == Tcp16Transport.HTTPS } -> {
                            DpiSuiteSkipReason.NOT_APPLICABLE
                        }

                        else -> {
                            DpiSuiteSkipReason.PREREQUISITE_UNAVAILABLE
                        }
                    }
                if (reason == null) {
                    DpiSuiteProbeResult.AllowlistSni(probes.findAllowlistSni(tcp16Results))
                } else {
                    DpiSuiteProbeResult.Skipped(DpiProbeKind.WHITELIST_SNI, reason)
                }
            }
        }
    }

    private fun noValidTargets(kind: DpiProbeKind): DpiSuiteProbeResult.Skipped =
        DpiSuiteProbeResult.Skipped(kind, DpiSuiteSkipReason.NO_VALID_TARGETS)

    private companion object {
        private const val ProbeProgressTotal = 1
        private const val MinProbeConcurrency = 1
        private const val QuicH3MaxConcurrency = 8
        private const val QuicH3MaxTargets = 128
        private const val EchReadinessMaxConcurrency = 4
        private const val SilentStubIpTimeoutMs = 5_000L
        private val SequentialProbeKinds =
            setOf(
                DpiProbeKind.DOMAIN_REACHABILITY,
                DpiProbeKind.ECH_READINESS,
                DpiProbeKind.TCP16,
                DpiProbeKind.WHITELIST_SNI,
            )
    }
}

private fun Throwable.throwIfCancellation() {
    if (this is CancellationException) {
        throw this
    }
}
