package com.poyka.ripdpi.diagnostics.dpi.dns

import com.poyka.ripdpi.core.detection.dpi.IpAddressClassifier
import com.poyka.ripdpi.core.detection.dpi.IpAddressType
import com.poyka.ripdpi.diagnostics.dpi.DpiAssetLoader
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetFilterDsl
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetFilterEvaluator
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.matchesFilterForIp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import kotlin.coroutines.EmptyCoroutineContext

enum class BootstrapVerdict {
    OK,
    SPOOFED,
    RESOLVE_FAILED,
    MIXED,
}

data class DohProviderFilter(
    val providerName: String,
    val dohHostname: String,
    val expectedFilter: String,
)

data class DohBootstrapResult(
    val providerName: String,
    val dohHostname: String,
    val expectedFilter: String,
    val addresses: List<DohBootstrapAddress>,
) {
    val verdict: BootstrapVerdict =
        when {
            addresses.isEmpty() -> BootstrapVerdict.RESOLVE_FAILED
            addresses.all { it.verdict == addresses.first().verdict } -> addresses.first().verdict
            else -> BootstrapVerdict.MIXED
        }
}

data class DohBootstrapAddress(
    val ip: String,
    val discoveredAsn: Int?,
    val discoveredOrg: String?,
    val verdict: BootstrapVerdict,
)

fun interface DohBootstrapResolver {
    suspend fun resolve(hostname: String): List<String>
}

object SystemOnlyDohBootstrapResolver : DohBootstrapResolver {
    override suspend fun resolve(hostname: String): List<String> =
        resolveBlockingDohBootstrap {
            InetAddress.getAllByName(hostname).mapNotNull { address -> address.hostAddress }
        }
}

private val PlatformLookupSlots = Semaphore(4)

internal suspend fun resolveBlockingDohBootstrap(lookup: () -> List<String>): List<String> {
    PlatformLookupSlots.acquire()
    return suspendCancellableCoroutine { continuation ->
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            try {
                if (continuation.isActive) {
                    continuation.resumeWith(runCatching(lookup))
                }
            } finally {
                PlatformLookupSlots.release()
            }
        }
    }
}

class DohBootstrapSpoofingDetector(
    private val resolver: DohBootstrapResolver = SystemOnlyDohBootstrapResolver,
    private val metadata: SubnetMetadataLookup,
    private val providers: List<DohProviderFilter>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun checkAll(): Map<String, DohBootstrapResult> =
        coroutineScope {
            providers
                .map { provider -> async { provider.providerName to check(provider) } }
                .awaitAll()
                .toMap()
        }

    private suspend fun check(provider: DohProviderFilter): DohBootstrapResult =
        withContext(ioDispatcher) {
            val addresses =
                try {
                    resolver.resolve(provider.dohHostname).distinct()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: IOException) {
                    emptyList()
                }
            DohBootstrapResult(
                provider.providerName,
                provider.dohHostname,
                provider.expectedFilter,
                addresses.map { ip -> provider.classify(ip) },
            )
        }

    private suspend fun DohProviderFilter.classify(bootstrapIp: String): DohBootstrapAddress {
        var nonPublic = false
        var asn: Int? = null
        var org: String? = null
        val verdict =
            try {
                nonPublic = !isPublicAddress(bootstrapIp)
                asn = metadata.asnForIp(bootstrapIp)
                org = metadata.orgTermsForIp(bootstrapIp).firstOrNull()
                if (nonPublic) {
                    BootstrapVerdict.SPOOFED
                } else {
                    classifyPublicMetadata(
                        bootstrapIp,
                        asn != null || org != null,
                    )
                }
            } catch (_: IOException) {
                if (nonPublic) BootstrapVerdict.SPOOFED else BootstrapVerdict.RESOLVE_FAILED
            }
        return DohBootstrapAddress(bootstrapIp, asn, org, verdict)
    }

    private suspend fun DohProviderFilter.classifyPublicMetadata(
        ip: String,
        knownOwner: Boolean,
    ): BootstrapVerdict {
        val filter = SubnetFilterDsl.parse(expectedFilter)
        val range = metadata.subnetForIp(ip)
        val matches = metadata.matchesFilterForIp(ip, filter)
        return when {
            matches || (
                range != null && range in
                    SubnetFilterEvaluator(
                        metadata,
                    ).evaluate(filter)
            ) -> BootstrapVerdict.OK

            !knownOwner && range == null -> BootstrapVerdict.RESOLVE_FAILED

            else -> BootstrapVerdict.SPOOFED
        }
    }
}

private fun isPublicAddress(ip: String): Boolean {
    val address =
        ip.takeIf { IpAddressClassifier.classify(it) == IpAddressType.PUBLIC }?.let(InetAddress::getByName)
            ?: return false
    val firstOctet = address.address.first().toInt() and ByteMask
    return when {
        address.isMulticastAddress -> false
        address is Inet6Address -> firstOctet and UlaMask != UlaPrefix
        address is Inet4Address -> firstOctet < ReservedV4FirstOctet
        else -> true
    }
}

private const val ByteMask = 0xFF

private const val UlaMask = 0xFE
private const val UlaPrefix = 0xFC

private const val ReservedV4FirstOctet = 240

fun DpiAssetLoader.loadDohProviderFilters(): List<DohProviderFilter> =
    loadDohProviderFiltersText().parseDohProviderFilters()

internal fun String.parseDohProviderFilters(): List<DohProviderFilter> {
    val providers = mutableListOf<MutableMap<String, String>>()
    var current: MutableMap<String, String>? = null
    lineSequence()
        .map { line -> line.trim() }
        .filter { line -> line.isNotEmpty() && !line.startsWith("#") }
        .forEach { line ->
            when {
                line.startsWith("- ") -> {
                    val provider = mutableMapOf<String, String>().also(providers::add)
                    current = provider
                    provider.putLine(line.removePrefix("- "))
                }

                else -> {
                    current?.putLine(line)
                }
            }
        }
    return providers.map { values ->
        DohProviderFilter(
            providerName = requireNotNull(values["name"]) { "Missing DoH provider name" },
            dohHostname = requireNotNull(values["dohHostname"]) { "Missing DoH provider hostname" },
            expectedFilter = requireNotNull(values["expectedFilter"]) { "Missing DoH provider filter" },
        )
    }
}

private fun MutableMap<String, String>.putLine(line: String) {
    val key = line.substringBefore(':').trim()
    val value = line.substringAfter(':', missingDelimiterValue = "").trim().trim('"')
    if (key.isNotBlank() && value.isNotBlank()) {
        put(key, value)
    }
}
