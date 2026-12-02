package com.poyka.ripdpi.diagnostics.dpi.subnet

import com.poyka.ripdpi.data.network.NumericIp
import com.poyka.ripdpi.serialization.RipDpiPrettyDefaultsJson
import inet.ipaddr.IPAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.min
import kotlin.random.Random

@Serializable
data class WhitelistAsn(
    val provider: String,
    val asn: Int,
)

@Serializable
data class CachedWhitelistSubnet(
    val provider: String,
    val asn: Int,
    val cidr: String,
)

data class WhitelistedSubnetConfig(
    val timeoutMs: Long = 5_000,
    val subnetSampleSize: Int = 25,
    val only24Prefix: Boolean = true,
)

data class CacheProgress(
    val provider: String,
    val asn: Int,
    val cachedCidrs: List<String>,
    val totalCached: Int,
)

data class SubnetCheckProgress(
    val result: WhitelistedSubnetResult,
    val checkedCount: Int,
    val totalCount: Int,
)

data class WhitelistedSubnetResult(
    val provider: String,
    val cidr: String,
    val asn: Int,
    val aliveSampled: Int,
    val tcpReachableCount: Int,
    val httpsResponseCount: Int,
    val httpsSuccessCount: Int,
    val tlsFailureCount: Int,
)

fun interface RipeStatPrefixSource {
    suspend fun announcedPrefixes(asn: Int): List<String>
}

class Ipv4WhitelistedSubnetDiscoverer(
    private val asns: List<WhitelistAsn>,
    private val ripeStat: RipeStatPrefixSource,
    private val cache: SubnetsCache,
    private val aliveProbe: SubnetAliveProbe,
    private val random: Random = Random.Default,
) {
    fun cacheSubnets(config: WhitelistedSubnetConfig = WhitelistedSubnetConfig()): Flow<CacheProgress> =
        flow {
            val cached = mutableListOf<CachedWhitelistSubnet>()
            for (asn in asns) {
                val cidrs =
                    ripeStat
                        .announcedPrefixes(asn.asn)
                        .filterIpv4Cidrs(config)
                cached += cidrs.map { cidr -> CachedWhitelistSubnet(asn.provider, asn.asn, cidr) }
                emit(
                    CacheProgress(
                        provider = asn.provider,
                        asn = asn.asn,
                        cachedCidrs = cidrs,
                        totalCached = cached.size,
                    ),
                )
            }
            cache.save(cached)
        }.flowOn(Dispatchers.IO)

    fun checkCachedSubnets(config: WhitelistedSubnetConfig = WhitelistedSubnetConfig()): Flow<SubnetCheckProgress> =
        flow {
            require(config.subnetSampleSize > 0) { "subnetSampleSize must be positive" }
            val cached = cache.load()
            cached.forEachIndexed { index, subnet ->
                val sampledIps = sampleIps(subnet.cidr, config.subnetSampleSize)
                val permits = Semaphore(SampleProbeConcurrency)
                val outcomes =
                    coroutineScope {
                        sampledIps
                            .map { ip -> async { permits.withPermit { aliveProbe.probe(ip, config.timeoutMs) } } }
                            .awaitAll()
                    }
                emit(
                    SubnetCheckProgress(
                        result =
                            WhitelistedSubnetResult(
                                provider = subnet.provider,
                                cidr = subnet.cidr,
                                asn = subnet.asn,
                                aliveSampled = outcomes.size,
                                tcpReachableCount = outcomes.count { it != SubnetAliveProbeResult.Unreachable },
                                httpsResponseCount = outcomes.count { it.receivedHttpsResponse },
                                httpsSuccessCount = outcomes.count { it == SubnetAliveProbeResult.HttpsSuccess },
                                tlsFailureCount = outcomes.count { it == SubnetAliveProbeResult.TlsFailure },
                            ),
                        checkedCount = index + 1,
                        totalCount = cached.size,
                    ),
                )
            }
        }.flowOn(Dispatchers.IO)

    private fun List<String>.filterIpv4Cidrs(config: WhitelistedSubnetConfig): List<String> =
        mapNotNull { cidr ->
            runCatching { Ipv4Cidr.parse(cidr) }.getOrNull()
        }.filter { cidr ->
            !config.only24Prefix || cidr.prefixLength == Ipv4SubnetPrefix24
        }.map { cidr -> cidr.value }

    private fun sampleIps(
        cidr: String,
        sampleSize: Int,
    ): List<String> {
        val range = Ipv4Cidr.parse(cidr)
        val count = min(sampleSize.toLong(), range.hostCount).toInt()
        val offsets =
            if (count.toLong() == range.hostCount) {
                (0L until count.toLong()).shuffled(random)
            } else {
                generateSequence { random.nextLong(range.hostCount) }.distinct().take(count).toList()
            }
        return offsets.map(range::host)
    }

    private companion object {
        const val SampleProbeConcurrency = 8
    }
}

class SubnetsCache(
    private val file: File,
    private val json: Json = RipDpiPrettyDefaultsJson,
) {
    fun load(): List<CachedWhitelistSubnet> =
        if (!file.exists()) {
            emptyList()
        } else {
            try {
                json.decodeFromString(ListSerializer(CachedWhitelistSubnet.serializer()), file.readText())
            } catch (_: SerializationException) {
                file.delete()
                emptyList()
            }
        }

    fun save(subnets: List<CachedWhitelistSubnet>) {
        val directory = requireNotNull(file.absoluteFile.parentFile)
        directory.mkdirs()
        val staged = File.createTempFile(file.name, ".tmp", directory)
        try {
            staged.writeText(json.encodeToString(ListSerializer(CachedWhitelistSubnet.serializer()), subnets))
            Files.move(
                staged.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            staged.delete()
        }
    }
}

fun List<WhitelistedSubnetResult>.toWhitelistedSubnetCsv(): String =
    buildString {
        appendLine(
            "provider,cidr,alive_count,whitelisted,asn,sampled_count," +
                "https_response_count,tls_failure_count,https_success_count",
        )
        this@toWhitelistedSubnetCsv.forEach { result ->
            appendLine(
                "${result.provider.csvCell()},${result.cidr.csvCell()},${result.tcpReachableCount},," +
                    "${result.asn},${result.aliveSampled}," +
                    "${result.httpsResponseCount},${result.tlsFailureCount},${result.httpsSuccessCount}",
            )
        }
    }

private fun String.csvCell(): String =
    if (any { char -> char == ',' || char == '"' || char == '\n' }) {
        "\"" + replace("\"", "\"\"") + "\""
    } else {
        this
    }

private data class Ipv4Cidr(
    val value: String,
    val firstHost: IPAddress,
    val hostCount: Long,
    val prefixLength: Int,
) {
    fun host(offset: Long): String = firstHost.increment(offset).toNormalizedString()

    companion object {
        fun parse(cidr: String): Ipv4Cidr {
            val parsed = requireNotNull(NumericIp.parseCidr(cidr)) { "Invalid IPv4 CIDR: $cidr" }
            require(parsed.address.isIPv4) { "Invalid IPv4 CIDR: $cidr" }
            val includesBoundaryAddresses = parsed.prefixLength >= PointToPointPrefix
            return Ipv4Cidr(
                value = parsed.toCanonicalString(),
                firstHost = parsed.networkAddress.increment(if (includesBoundaryAddresses) 0L else 1L),
                hostCount = parsed.network.count.toLong() - if (includesBoundaryAddresses) 0 else BoundaryAddressCount,
                prefixLength = parsed.prefixLength,
            )
        }
    }
}

private const val PointToPointPrefix = 31
private const val BoundaryAddressCount = 2
private const val Ipv4SubnetPrefix24 = 24
