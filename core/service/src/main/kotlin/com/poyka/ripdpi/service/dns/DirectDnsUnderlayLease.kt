package com.poyka.ripdpi.service.dns

import com.poyka.ripdpi.data.NumericIp
import java.io.FileDescriptor
import java.net.Inet6Address
import java.net.InetAddress

internal data class DirectDnsUnderlayLease<T>(
    val network: T,
    val networkGeneration: Long,
    val policyGeneration: Long,
    val leaseGeneration: Long,
)

internal data class ResolverUnderlaySnapshot<T>(
    val network: T,
    val generation: Long,
)

internal fun <T, R> resolveOnCurrentUnderlay(
    snapshot: () -> ResolverUnderlaySnapshot<T>?,
    resolve: (T) -> R,
): R? {
    val initial = snapshot() ?: return null
    val result = resolve(initial.network)
    return result.takeIf { snapshot() == initial }
}

private data class DirectDnsPreparedPolicy(
    val token: Long,
    val policyGeneration: Long,
    val candidates: Set<InetAddress>,
    val networkGeneration: Long?,
    val directUnderlayRequired: Boolean,
)

internal class DirectDnsUnderlayLeaseState<T> {
    private var networkGeneration = 0L
    private var policyGeneration = 0L
    private var leaseGeneration = 0L
    private var preparationToken = 0L
    private var network: T? = null
    private var networkDns: Set<InetAddress> = emptySet()
    private var preparedPolicy: DirectDnsPreparedPolicy? = null
    private var committedPolicy: DirectDnsPreparedPolicy? = null
    private var preparedLease: DirectDnsUnderlayLease<T>? = null
    private var committedLease: DirectDnsUnderlayLease<T>? = null

    fun capture(
        candidate: T?,
        snapshotGeneration: Long,
        eligible: Boolean,
        dnsServers: Set<InetAddress>,
    ): Boolean {
        val nextNetwork = candidate.takeIf { eligible }
        val nextDns = dnsServers.takeIf { eligible }.orEmpty().withoutLinkLocalResolvers()
        if (network == nextNetwork && networkGeneration == snapshotGeneration && networkDns == nextDns) return false
        networkGeneration = snapshotGeneration
        leaseGeneration += 1
        network = nextNetwork
        networkDns = nextDns
        val previousCommitted = committedLease
        refreshLeases()
        return previousCommitted != committedLease
    }

    fun invalidate(candidate: T): Boolean {
        if (network != candidate) return false
        networkGeneration += 1
        leaseGeneration += 1
        network = null
        networkDns = emptySet()
        refreshLeases()
        return true
    }

    fun preparePolicy(
        candidates: Set<InetAddress>,
        complete: Boolean,
        networkGeneration: Long?,
        required: Boolean = candidates.isNotEmpty(),
    ): Long {
        policyGeneration += 1
        preparationToken += 1
        preparedPolicy =
            DirectDnsPreparedPolicy(
                token = preparationToken,
                policyGeneration = policyGeneration,
                candidates = candidates.takeIf { complete }.orEmpty(),
                networkGeneration = networkGeneration.takeIf { complete },
                directUnderlayRequired = required,
            )
        preparedLease = buildLease(preparedPolicy, preparedLease)
        return preparationToken
    }

    fun commitPrepared(token: Long): Boolean {
        val policy = preparedPolicy?.takeIf { it.token == token } ?: return false
        committedPolicy = policy
        committedLease = preparedLease
        preparedPolicy = null
        preparedLease = null
        return true
    }

    fun abortPrepared(token: Long): Boolean {
        if (preparedPolicy?.token != token) return false
        preparedPolicy = null
        preparedLease = null
        return true
    }

    fun failClosed(token: Long): Boolean {
        val prepared = preparedPolicy?.takeIf { it.token == token }
        val committed = committedPolicy?.takeIf { it.token == token }
        val replacement = prepared ?: committed ?: return false
        preparedPolicy = null
        preparedLease = null
        committedPolicy =
            replacement.copy(
                candidates = emptySet(),
                networkGeneration = null,
            )
        committedLease = null
        return true
    }

    fun stop() {
        networkGeneration += 1
        leaseGeneration += 1
        network = null
        networkDns = emptySet()
        preparedPolicy = null
        committedPolicy = null
        preparedLease = null
        committedLease = null
    }

    fun clearCommittedIfSame(snapshot: DirectDnsUnderlayLease<T>?) {
        if (committedLease === snapshot) committedLease = null
    }

    fun preparedLease(token: Long): DirectDnsUnderlayLease<T>? =
        preparedLease?.takeIf { preparedPolicy?.token == token }

    fun committedLease(): DirectDnsUnderlayLease<T>? = committedLease

    fun preparedRequiresDirectUnderlay(token: Long): Boolean =
        preparedPolicy?.takeIf { it.token == token }?.directUnderlayRequired == true

    fun committedRequiresDirectUnderlay(): Boolean = committedPolicy?.directUnderlayRequired == true

    fun policySnapshot(): Pair<Long, Set<InetAddress>>? =
        if (network != null && networkDns.isNotEmpty()) networkGeneration to networkDns else null

    fun isCommittedCurrent(generation: Long): Boolean = committedLease?.leaseGeneration == generation

    private fun refreshLeases() {
        preparedLease = buildLease(preparedPolicy, preparedLease)
        committedLease = buildLease(committedPolicy, committedLease)
    }

    private fun buildLease(
        policy: DirectDnsPreparedPolicy?,
        current: DirectDnsUnderlayLease<T>?,
    ): DirectDnsUnderlayLease<T>? {
        val currentNetwork = network
        val currentPolicy = policy ?: return null
        val complete = currentPolicy.candidates.isNotEmpty() && networkDns.isNotEmpty()
        val exactGeneration = currentPolicy.networkGeneration == networkGeneration
        val exactDns = networkDns == currentPolicy.candidates
        val authorized = complete && exactGeneration && exactDns
        return if (currentNetwork != null && authorized) {
            current?.takeIf {
                it.network == currentNetwork &&
                    it.networkGeneration == networkGeneration &&
                    it.policyGeneration == currentPolicy.policyGeneration
            } ?: run {
                leaseGeneration += 1
                DirectDnsUnderlayLease(
                    currentNetwork,
                    networkGeneration,
                    currentPolicy.policyGeneration,
                    leaseGeneration,
                )
            }
        } else {
            null
        }
    }
}

internal interface DirectDnsFileDescriptor : AutoCloseable {
    val fileDescriptor: FileDescriptor
}

internal interface DirectDnsSocketBindingOps<T> {
    fun protect(fd: Int): Boolean

    fun duplicate(fd: Int): DirectDnsFileDescriptor

    fun bind(
        network: T,
        fileDescriptor: FileDescriptor,
    )
}

internal fun isDirectDnsUnderlayEligible(
    hasInternet: Boolean,
    validated: Boolean,
    notVpn: Boolean,
    captivePortal: Boolean,
): Boolean = hasInternet && validated && notVpn && !captivePortal

internal fun <T> applyPreparedDirectDnsLease(
    current: DirectDnsUnderlayLease<T>?,
    directUnderlayRequired: Boolean = current != null,
    publish: (List<T>?) -> Boolean,
    clearIfSame: (DirectDnsUnderlayLease<T>?) -> Unit,
    stillCurrent: () -> Boolean = { true },
): Boolean {
    val accepted = runCatching { publish(vpnUnderlay(current, directUnderlayRequired)) }.getOrDefault(false)
    return when {
        !accepted -> clearRejectedDirectDnsLease(current, directUnderlayRequired, publish, clearIfSame)
        current != null && !stillCurrent() -> clearStaleDirectDnsLease(current, publish, clearIfSame)
        else -> current != null
    }
}

private fun <T> clearRejectedDirectDnsLease(
    current: DirectDnsUnderlayLease<T>?,
    directUnderlayRequired: Boolean,
    publish: (List<T>?) -> Boolean,
    clearIfSame: (DirectDnsUnderlayLease<T>?) -> Unit,
): Boolean {
    clearIfSame(current)
    if (current != null && directUnderlayRequired) runCatching { publish(emptyList()) }
    return false
}

private fun <T> clearStaleDirectDnsLease(
    current: DirectDnsUnderlayLease<T>,
    publish: (List<T>?) -> Boolean,
    clearIfSame: (DirectDnsUnderlayLease<T>?) -> Unit,
): Boolean {
    clearIfSame(current)
    runCatching { publish(emptyList()) }
    return false
}

internal fun <T> vpnUnderlay(
    current: DirectDnsUnderlayLease<T>?,
    directUnderlayRequired: Boolean,
): List<T>? = current?.let { listOf(it.network) } ?: emptyList<T>().takeIf { directUnderlayRequired }

internal fun <T> leaseGenerationOrZero(current: DirectDnsUnderlayLease<T>?): Long = current?.leaseGeneration ?: 0L

@Suppress("TooGenericExceptionCaught")
internal inline fun <T> registerPublishedCallback(
    lock: Any,
    prepare: () -> T?,
    register: (T) -> Unit,
    rollback: (T) -> Unit,
): Boolean =
    synchronized(lock) {
        val candidate = prepare() ?: return@synchronized false
        try {
            register(candidate)
            true
        } catch (error: RuntimeException) {
            rollback(candidate)
            throw error
        }
    }

internal fun <T> bindDirectDnsSocketLease(
    fd: Int,
    generation: Long,
    lease: () -> DirectDnsUnderlayLease<T>?,
    isCurrent: (Long) -> Boolean,
    ops: DirectDnsSocketBindingOps<T>,
): Boolean {
    val snapshot = lease()?.takeIf { it.leaseGeneration == generation } ?: return false
    val protected = runCatching { ops.protect(fd) }.getOrDefault(false)
    return protected &&
        runCatching {
            ops.duplicate(fd).use { duplicate -> ops.bind(snapshot.network, duplicate.fileDescriptor) }
        }.isSuccess &&
        isCurrent(generation)
}

/**
 * Link-local resolvers need an interface scope that a numeric policy literal cannot carry, so the
 * split-DNS policy skips them; the lease compares only the remaining resolvers.
 */
internal fun Set<InetAddress>.withoutLinkLocalResolvers(): Set<InetAddress> =
    filterNotTo(mutableSetOf()) { it is Inet6Address && it.isLinkLocalAddress }

internal fun parseDirectDnsNumericAddress(value: String): InetAddress? = NumericIp.parseAddress(value)?.toInetAddress()

internal fun shouldPublishDirectDnsLease(
    snapshotChanged: Boolean,
    livePublicationEnabled: Boolean,
): Boolean = snapshotChanged && livePublicationEnabled
