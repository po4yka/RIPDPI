package com.poyka.ripdpi.diagnostics.dpi.dns

import com.poyka.ripdpi.data.network.NumericIp
import com.poyka.ripdpi.diagnostics.dpi.dns.BootstrapVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapSpoofingDetector
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseOutcome
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseSemantics
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

enum class DnsIntegrityVerdict {
    DNS_OK,
    FAKE_IP,
    DNS_SUBSTITUTION,
    DNS_INTERCEPTION,
    FAKE_NXDOMAIN,
    DOH_BLOCKED,
    UNKNOWN,
    DNS_DISAGREEMENT,
    UDP_UNAVAILABLE,
    ENCRYPTED_UNAVAILABLE,
    DNS_NEGATIVE,
    DNS_PARTIAL_AGREEMENT,
    DNS_FAILURE_AGREEMENT,
}

data class DnsIntegrityDomainResult(
    val domain: String,
    val verdict: DnsIntegrityVerdict,
    val udpRecords: List<String>,
    val dohJsonIps: Set<String>,
    val dohWireIps: Set<String>,
    val notes: List<String> = emptyList(),
    val udpResponse: DnsResponseSemantics? = null,
    val dohJsonResponse: DnsResponseSemantics? = null,
    val dohWireResponse: DnsResponseSemantics? = null,
    val udpResolver: String? = null,
    val dohJsonResolver: String? = null,
    val dohWireResolver: String? = null,
    val dohJsonProfile: DohResolverProfile? = null,
    val dohWireProfile: DohResolverProfile? = null,
) {
    val udpIps: Set<String> = udpRecords.filter(::isDnsIpv4).toSet()
    val dohIps: Set<String> = dohJsonIps + dohWireIps
}

data class DnsIntegrityResult(
    val domains: List<DnsIntegrityDomainResult>,
    val stubIps: Set<String>,
    val dohBlocked: Int,
    val doqResults: List<DoqProbeResult> = emptyList(),
    val dohBootstrapResults: List<DohBootstrapResult> = emptyList(),
    val doqExpectedChecks: Int? = doqResults.size.takeIf { it > 0 },
) {
    val bootstrapFlagged: Int = dohBootstrapResults.count { it.verdict != BootstrapVerdict.OK }
    val doqFlagged: Int = doqResults.count { it.verdict != DoqVerdict.DOQ_OK }
    val doqMissing: Int = ((doqExpectedChecks ?: 0) - doqResults.size).coerceAtLeast(0)
    val doqIncomplete: Boolean = doqExpectedChecks == 0 || doqMissing > 0 || doqFlagged > 0
    val dohUnavailable: Int =
        domains.count {
            it.verdict == DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE || it.verdict == DnsIntegrityVerdict.DOH_BLOCKED
        }
}

class DnsIntegrityChecker(
    private val udpProbe: DnsUdpProbe = DatagramSocketDnsUdpProbe(),
    private val dohJsonProbe: DnsAddressProbe = DohJsonAddressProbe(),
    private val dohWireProbe: DnsAddressProbe = DohWireAddressProbe(),
    private val doqProbe: DoqIntegrityProbe? = null,
    private val dohBootstrapDetector: DohBootstrapSpoofingDetector? = null,
) {
    suspend fun check(domains: List<String>): DnsIntegrityResult = check(domains, doqProbe)

    suspend fun collectStubIps(domains: List<String>): Set<String> = check(domains, probe = null).stubIps

    private suspend fun check(
        domains: List<String>,
        probe: DoqIntegrityProbe?,
    ): DnsIntegrityResult {
        val dohBootstrapResults = runDohBootstrapDetector()
        val excludedDohHostnames = dohBootstrapResults.excludedDohHostnames()
        val permits = Semaphore(DomainConcurrency)
        val results =
            coroutineScope {
                domains
                    .map { domain -> async { permits.withPermit { checkDomain(domain, excludedDohHostnames) } } }
                    .awaitAll()
            }
        val doqResults = runDoqProbe(probe, domains, results)
        val encryptedIps = results.flatMapTo(hashSetOf()) { it.dohIps }
        val stubIps =
            results
                .filter { result ->
                    result.dohJsonIps.isNotEmpty() &&
                        result.dohJsonIps == result.dohWireIps &&
                        listOfNotNull(result.udpResponse, result.dohJsonResponse, result.dohWireResponse)
                            .all { it.outcome == DnsResponseOutcome.ANSWER }
                }.flatMap { result ->
                    val queryName = result.domain.removeSuffix(".").lowercase()
                    (result.udpIps - encryptedIps).map { ip -> ip to queryName }
                }.distinct()
                .groupingBy { (ip, _) -> ip }
                .eachCount()
                .filterValues { count -> count >= StubIpMinimumOccurrences }
                .keys
                .toSortedSet()
        return DnsIntegrityResult(
            domains = results,
            stubIps = stubIps,
            dohBlocked = results.count { result -> result.verdict == DnsIntegrityVerdict.DOH_BLOCKED },
            doqResults = doqResults,
            dohBootstrapResults = dohBootstrapResults,
            doqExpectedChecks = probe?.expectedChecks(domains),
        )
    }

    private suspend fun runDohBootstrapDetector(): List<DohBootstrapResult> =
        dohBootstrapDetector
            ?.checkAll()
            ?.values
            ?.toList()
            .orEmpty()

    private fun List<DohBootstrapResult>.excludedDohHostnames(): Set<String> =
        filter { result -> result.verdict != BootstrapVerdict.OK }
            .mapTo(linkedSetOf()) { result -> result.dohHostname }

    private suspend fun runDoqProbe(
        probe: DoqIntegrityProbe?,
        domains: List<String>,
        results: List<DnsIntegrityDomainResult>,
    ): List<DoqProbeResult> {
        if (probe == null) return emptyList()
        val dohResults =
            results.associate { result ->
                val json =
                    DnsProbeAnswer(
                        result.dohJsonIps.toList(),
                        result.dohJsonResponse,
                        result.dohJsonResolver,
                        result.dohJsonProfile,
                    )
                val wire =
                    DnsProbeAnswer(
                        result.dohWireIps.toList(),
                        result.dohWireResponse,
                        result.dohWireResolver,
                        result.dohWireProfile,
                    )
                result.domain to
                    listOf(
                        DoqBaselineObservation(DoqBaselineLane.JSON, json),
                        DoqBaselineObservation(DoqBaselineLane.WIRE, wire),
                    )
            }
        return probe.run(domains, dohResults)
    }

    private suspend fun checkDomain(
        domain: String,
        excludedDohHostnames: Set<String>,
    ): DnsIntegrityDomainResult =
        coroutineScope {
            val udp =
                async {
                    withTimeoutOrNull(UdpDomainBudgetMs) { dnsAttempt { udpProbe.response(domain) } }
                        ?: dnsFailure(DnsResponseOutcome.TIMEOUT)
                }
            val dohJson = async { dnsAttempt { dohJsonProbe.response(domain, excludedDohHostnames) } }
            val dohWire = async { dnsAttempt { dohWireProbe.response(domain, excludedDohHostnames) } }
            classify(domain, udp.await(), dohJson.await(), dohWire.await())
        }

    private fun classify(
        domain: String,
        udp: DnsProbeAnswer,
        dohJson: DnsProbeAnswer,
        dohWire: DnsProbeAnswer,
    ): DnsIntegrityDomainResult {
        val jsonIps = dohJson.ipv4Addresses()
        val wireIps = dohWire.ipv4Addresses()
        val verdict = compareResponses(udp, listOf(dohJson.response, dohWire.response), listOf(jsonIps, wireIps))
        return DnsIntegrityDomainResult(
            domain = domain,
            verdict = verdict,
            udpRecords = udp.legacyRecords(),
            dohJsonIps = jsonIps,
            dohWireIps = wireIps,
            notes = verdict.notes(),
            udpResponse = udp.response,
            dohJsonResponse = dohJson.response,
            dohWireResponse = dohWire.response,
            udpResolver = udp.resolver,
            dohJsonResolver = dohJson.resolver,
            dohWireResolver = dohWire.resolver,
            dohJsonProfile = dohJson.dohProfile,
            dohWireProfile = dohWire.dohProfile,
        )
    }

    private fun compareResponses(
        udp: DnsProbeAnswer,
        encrypted: List<DnsResponseSemantics?>,
        encryptedIps: List<Set<String>>,
    ): DnsIntegrityVerdict {
        val udpResponse = udp.response
        val udpIps = udp.ipv4Addresses()
        val udpNegative =
            udpResponse?.outcome?.isNegativeDnsAnswer() == true || DnsWireBuilder.NXDOMAIN in udp.addresses
        val encryptedNegatives = encrypted.filterNotNull().filter { it.outcome.isNegativeDnsAnswer() }
        val positives = encryptedIps.filter { it.isNotEmpty() }
        val sameResponse =
            udpResponse
                ?.takeIf { response ->
                    response.rcode != null &&
                        encrypted.all { it?.outcome == response.outcome && it.rcode == response.rcode }
                }?.outcome
        return when {
            sameResponse?.isNegativeDnsAnswer() == true -> DnsIntegrityVerdict.DNS_NEGATIVE
            sameResponse in DnsFailureOutcomes -> DnsIntegrityVerdict.DNS_FAILURE_AGREEMENT
            udpIps.isNotEmpty() -> compareAddresses(udpIps, positives, encryptedNegatives.isNotEmpty())
            udpNegative && positives.isNotEmpty() -> DnsIntegrityVerdict.DNS_DISAGREEMENT
            udpNegative && encryptedNegatives.isNotEmpty() -> compareNegativeResponses(udp, encryptedNegatives)
            positives.isNotEmpty() || encryptedNegatives.isNotEmpty() -> DnsIntegrityVerdict.UDP_UNAVAILABLE
            else -> DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE
        }
    }

    private fun compareAddresses(
        udpIps: Set<String>,
        positives: List<Set<String>>,
        encryptedNegative: Boolean,
    ): DnsIntegrityVerdict =
        when {
            encryptedNegative -> DnsIntegrityVerdict.DNS_DISAGREEMENT
            positives.isEmpty() -> DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE
            positives.all { it == udpIps } && positives.size == EncryptedLanes -> DnsIntegrityVerdict.DNS_OK
            udpIps.any(::isFakeIp) && positives.all { it.intersect(udpIps).isEmpty() } -> DnsIntegrityVerdict.FAKE_IP
            positives.any { !dnsAnswersOverlap(udpIps, it) } -> DnsIntegrityVerdict.DNS_DISAGREEMENT
            else -> DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT
        }

    private fun compareNegativeResponses(
        udp: DnsProbeAnswer,
        encryptedNegatives: List<DnsResponseSemantics>,
    ): DnsIntegrityVerdict {
        val udpOutcome = udp.response?.outcome ?: DnsResponseOutcome.NXDOMAIN
        return if (encryptedNegatives.all { it.outcome == udpOutcome }) {
            DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT
        } else {
            DnsIntegrityVerdict.DNS_DISAGREEMENT
        }
    }

    private fun DnsProbeAnswer.ipv4Addresses(): Set<String> = addresses.filter(::isDnsIpv4).toSet()

    private suspend fun DnsUdpProbe.response(domain: String): DnsProbeAnswer =
        if (this is SemanticDnsUdpProbe) resolveResponse(domain) else DnsProbeAnswer(resolveA(domain))

    private suspend fun DnsAddressProbe.response(
        domain: String,
        excluded: Set<String>,
    ): DnsProbeAnswer =
        when (this) {
            is SemanticDnsAddressProbe -> resolveResponse(domain, excluded)
            is BootstrapFilterableDnsAddressProbe -> DnsProbeAnswer(resolveA(domain, excluded).toList())
            else -> DnsProbeAnswer(resolveA(domain).toList())
        }

    private fun DnsIntegrityVerdict.notes(): List<String> =
        when (this) {
            DnsIntegrityVerdict.DNS_OK -> {
                emptyList()
            }

            DnsIntegrityVerdict.FAKE_IP -> {
                listOf("UDP resolver returned a 198.18/15 fake-IP answer")
            }

            DnsIntegrityVerdict.DNS_SUBSTITUTION -> {
                listOf("UDP and DoH answers have no shared A record")
            }

            DnsIntegrityVerdict.DNS_INTERCEPTION -> {
                listOf("UDP/53 failed while DoH returned A records")
            }

            DnsIntegrityVerdict.FAKE_NXDOMAIN -> {
                listOf("UDP returned NXDOMAIN while DoH resolved the domain")
            }

            DnsIntegrityVerdict.DOH_BLOCKED -> {
                listOf("Both DoH comparison methods failed")
            }

            DnsIntegrityVerdict.DNS_DISAGREEMENT -> {
                listOf(
                    "Resolvers returned different DNS answers; the cause is unverified",
                )
            }

            DnsIntegrityVerdict.UDP_UNAVAILABLE -> {
                listOf(
                    "UDP supplied no usable answer; this does not prove interception",
                )
            }

            DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE -> {
                listOf(
                    "No usable encrypted comparison; this does not prove blocking",
                )
            }

            DnsIntegrityVerdict.DNS_NEGATIVE -> {
                listOf("Resolvers returned the same negative DNS outcome")
            }

            DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT -> {
                listOf("DNS replies have partial coverage or overlap")
            }

            DnsIntegrityVerdict.DNS_FAILURE_AGREEMENT -> {
                listOf("Resolvers returned the same DNS error")
            }

            DnsIntegrityVerdict.UNKNOWN -> {
                listOf("DNS comparison was inconclusive")
            }
        }

    private companion object {
        private const val EncryptedLanes = 2
        private const val StubIpMinimumOccurrences = 2
        private const val DomainConcurrency = 8
        private const val UdpDomainBudgetMs = 10_000L
    }
}

private val DnsFailureOutcomes =
    setOf(
        DnsResponseOutcome.SERVFAIL,
        DnsResponseOutcome.REFUSED,
        DnsResponseOutcome.OTHER_RCODE,
    )

private fun isFakeIp(ip: String): Boolean = NumericIp.parseAddress(ip)?.let(FakeIpRange::contains) == true

private val FakeIpRange = requireNotNull(NumericIp.parseCidr("198.18.0.0/15"))

internal fun dnsAnswersOverlap(
    first: Set<String>,
    second: Set<String>,
): Boolean =
    first.intersect(second).isNotEmpty() ||
        first.mapTo(hashSetOf(), ::ipv4Slash24).intersect(second.mapTo(hashSetOf(), ::ipv4Slash24)).isNotEmpty()

private fun ipv4Slash24(ip: String): String = ip.substringBeforeLast('.')
