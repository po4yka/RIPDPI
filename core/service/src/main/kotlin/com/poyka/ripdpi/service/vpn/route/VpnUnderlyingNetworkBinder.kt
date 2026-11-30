package com.poyka.ripdpi.service.vpn.route

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import com.poyka.ripdpi.service.dns.DirectDnsFileDescriptor
import com.poyka.ripdpi.service.dns.DirectDnsSocketBindingOps
import com.poyka.ripdpi.service.dns.DirectDnsUnderlayAuthority
import com.poyka.ripdpi.service.dns.DirectDnsUnderlayLease
import com.poyka.ripdpi.service.dns.DirectDnsUnderlayLeaseState
import com.poyka.ripdpi.service.dns.ResolverUnderlaySnapshot
import com.poyka.ripdpi.service.dns.applyPreparedDirectDnsLease
import com.poyka.ripdpi.service.dns.bindDirectDnsSocketLease
import com.poyka.ripdpi.service.dns.leaseGenerationOrZero
import com.poyka.ripdpi.service.dns.parseDirectDnsNumericAddress
import com.poyka.ripdpi.service.dns.registerPublishedCallback
import com.poyka.ripdpi.service.dns.resolveOnCurrentUnderlay
import com.poyka.ripdpi.service.dns.shouldPublishDirectDnsLease
import com.poyka.ripdpi.service.dns.vpnUnderlay
import java.io.FileDescriptor

internal class VpnUnderlyingNetworkBinder(
    private val service: VpnService,
    private val authority: DirectDnsUnderlayAuthority,
) {
    private val connectivityManager = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val state = DirectDnsUnderlayLeaseState<Network>()
    private val publicationLock = Any()
    private val socketBindingOps =
        object : DirectDnsSocketBindingOps<Network> {
            override fun protect(fd: Int): Boolean = service.protect(fd)

            override fun duplicate(fd: Int): DirectDnsFileDescriptor {
                val descriptor = ParcelFileDescriptor.fromFd(fd)
                return object : DirectDnsFileDescriptor {
                    override val fileDescriptor: FileDescriptor = descriptor.fileDescriptor

                    override fun close() = descriptor.close()
                }
            }

            override fun bind(
                network: Network,
                fileDescriptor: FileDescriptor,
            ) = network.bindSocket(fileDescriptor)
        }
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var callbackEpoch: Long? = null
    private var livePublicationEnabled = false

    @android.annotation.SuppressLint("MissingPermission")
    fun start() {
        if (!hasPermission) return
        registerPublishedCallback(
            lock = publicationLock,
            prepare = {
                if (callback != null) {
                    null
                } else {
                    val epoch = authority.beginCallbackEpoch()
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            transition(epoch) { authority.onAvailable(epoch, network) }
                        }

                        override fun onCapabilitiesChanged(
                            network: Network,
                            capabilities: NetworkCapabilities,
                        ) {
                            transition(epoch) { authority.onCapabilitiesChanged(epoch, network, capabilities) }
                        }

                        override fun onLinkPropertiesChanged(
                            network: Network,
                            linkProperties: LinkProperties,
                        ) {
                            transition(epoch) { authority.onLinkPropertiesChanged(epoch, network, linkProperties) }
                        }

                        override fun onLost(network: Network) {
                            transition(epoch) { authority.onLost(epoch, network) }
                        }
                    }.also { candidate ->
                        callback = candidate
                        callbackEpoch = epoch
                    }
                }
            },
            register = connectivityManager::registerDefaultNetworkCallback,
            rollback = {
                callback = null
                callbackEpoch?.let(authority::endCallbackEpoch)
                callbackEpoch = null
                livePublicationEnabled = false
                val directUnderlayRequired =
                    synchronized(this) {
                        val required = state.committedRequiresDirectUnderlay()
                        state.stop()
                        required
                    }
                publish(vpnUnderlay<Network>(null, directUnderlayRequired)?.toTypedArray())
            },
        )
    }

    fun stop() {
        val registeredCallback: ConnectivityManager.NetworkCallback?
        synchronized(publicationLock) {
            registeredCallback = callback
            callback = null
            callbackEpoch?.let(authority::endCallbackEpoch)
            callbackEpoch = null
            livePublicationEnabled = false
            val directUnderlayRequired =
                synchronized(this) {
                    val required = state.committedRequiresDirectUnderlay()
                    state.stop()
                    required
                }
            publish(vpnUnderlay<Network>(null, directUnderlayRequired)?.toTypedArray())
        }
        registeredCallback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
    }

    suspend fun awaitEligibleUnderlay() {
        val epoch =
            synchronized(publicationLock) { callbackEpoch }
                ?: error("VPN underlay observer is unavailable")
        while (true) {
            authority.awaitEligible(epoch)
            val stillEligible =
                synchronized(publicationLock) {
                    callbackEpoch == epoch && authority.snapshot(epoch) != null
                }
            if (stillEligible) return
        }
    }

    fun preparePolicy(
        candidates: List<String>,
        leaseGeneration: Long?,
    ): Long {
        val parsed = candidates.mapNotNull(::parseDirectDnsNumericAddress).toSet()
        return synchronized(publicationLock) {
            synchronized(this) {
                state.preparePolicy(
                    candidates = parsed,
                    complete = parsed.size == candidates.size,
                    networkGeneration = leaseGeneration,
                    required = candidates.isNotEmpty(),
                )
            }
        }
    }

    fun commitPreparedLease(token: Long): Boolean {
        synchronized(publicationLock) {
            val current = currentPreparedLeaseLocked(token)
            val directUnderlayRequired = synchronized(this) { state.preparedRequiresDirectUnderlay(token) }
            val published =
                runCatching {
                    publish(vpnUnderlay(current, directUnderlayRequired)?.toTypedArray())
                }.getOrDefault(false)
            val stillCurrent = current == null || currentPreparedLeaseLocked(token) === current
            val committed =
                synchronized(this) {
                    if (published && stillCurrent) {
                        state.commitPrepared(token)
                    } else {
                        state.failClosed(token)
                    }
                }
            livePublicationEnabled = true
            if (!published || !stillCurrent) applyCommittedLeaseLocked()
            return committed && published && stillCurrent && current != null
        }
    }

    fun abortPreparedLease(token: Long) {
        synchronized(publicationLock) {
            synchronized(this) { state.abortPrepared(token) }
        }
    }

    fun failClosedPreparedLease(token: Long) {
        synchronized(publicationLock) {
            if (!synchronized(this) { state.failClosed(token) }) return
            livePublicationEnabled = true
            applyCommittedLeaseLocked()
        }
    }

    private fun applyCommittedLeaseLocked(): Boolean {
        val current = currentCommittedLeaseLocked()
        val directUnderlayRequired = synchronized(this) { state.committedRequiresDirectUnderlay() }
        return applyPreparedDirectDnsLease(
            current = current,
            directUnderlayRequired = directUnderlayRequired,
            publish = { networks -> publish(networks?.toTypedArray()) },
            clearIfSame = { snapshot -> synchronized(this) { state.clearCommittedIfSame(snapshot) } },
            stillCurrent = { currentCommittedLeaseLocked() === current },
        )
    }

    fun applyToBuilder(
        builder: android.net.VpnService.Builder,
        token: Long,
    ) {
        synchronized(publicationLock) {
            val current = currentPreparedLeaseLocked(token)
            val directUnderlayRequired = synchronized(this) { state.preparedRequiresDirectUnderlay(token) }
            builder.setUnderlyingNetworks(vpnUnderlay(current, directUnderlayRequired)?.toTypedArray())
        }
    }

    @Keep
    fun directDnsLeaseGeneration(): Long =
        synchronized(publicationLock) {
            leaseGenerationOrZero(currentCommittedLeaseLocked())
        }

    @Keep
    fun isDirectDnsLeaseCurrent(generation: Long): Boolean =
        synchronized(publicationLock) { currentCommittedLeaseLocked()?.leaseGeneration == generation }

    @Keep
    fun bindDirectDnsSocket(
        fd: Int,
        generation: Long,
    ): Boolean =
        synchronized(publicationLock) {
            bindDirectDnsSocketLease(
                fd = fd,
                generation = generation,
                lease = ::currentCommittedLeaseLocked,
                isCurrent = { currentCommittedLeaseLocked()?.leaseGeneration == it },
                ops = socketBindingOps,
            )
        }

    fun resolveHost(host: String): Array<String> {
        val addresses =
            resolveOnCurrentUnderlay(
                snapshot = { synchronized(publicationLock) { currentResolverUnderlayLocked() } },
                resolve = { network -> network.getAllByName(host).mapNotNull { it.hostAddress }.toTypedArray() },
            )
        return addresses ?: throw java.net.UnknownHostException("underlying network changed")
    }

    private fun syncAuthority(epoch: Long) {
        val (generation, snapshot) = authority.observation(epoch) ?: return
        val changed =
            synchronized(this) {
                state.capture(
                    candidate = snapshot?.network,
                    snapshotGeneration = generation,
                    eligible = snapshot != null,
                    dnsServers = snapshot?.directDnsServers.orEmpty(),
                )
            }
        if (shouldPublishDirectDnsLease(changed, livePublicationEnabled)) applyCommittedLeaseLocked()
    }

    private inline fun transition(
        epoch: Long,
        update: () -> Unit,
    ) {
        synchronized(publicationLock) {
            update()
            syncAuthority(epoch)
        }
    }

    private fun currentPreparedLeaseLocked(token: Long): DirectDnsUnderlayLease<Network>? {
        val snapshot = callbackEpoch?.let(authority::snapshot)
        return snapshot?.let { current ->
            synchronized(this) {
                state.preparedLease(token)?.takeIf { lease ->
                    lease.networkGeneration == current.generation &&
                        lease.network == current.network &&
                        state.policySnapshot()?.second == current.directDnsServers
                }
            }
        }
    }

    private fun currentCommittedLeaseLocked(): DirectDnsUnderlayLease<Network>? {
        val snapshot = callbackEpoch?.let(authority::snapshot)
        return snapshot?.let { current ->
            synchronized(this) {
                state.committedLease()?.takeIf { lease ->
                    lease.networkGeneration == current.generation &&
                        lease.network == current.network &&
                        state.policySnapshot()?.second == current.directDnsServers
                }
            }
        }
    }

    private fun currentResolverUnderlayLocked(): ResolverUnderlaySnapshot<Network>? =
        callbackEpoch
            ?.let(authority::snapshot)
            ?.let { snapshot -> ResolverUnderlaySnapshot(snapshot.network, snapshot.generation) }

    private fun publish(networks: Array<Network>?): Boolean =
        runCatching {
            service.setUnderlyingNetworks(networks)
        }.getOrDefault(false)

    private val hasPermission: Boolean
        get() =
            ContextCompat.checkSelfPermission(service, Manifest.permission.ACCESS_NETWORK_STATE) ==
                PackageManager.PERMISSION_GRANTED
}
