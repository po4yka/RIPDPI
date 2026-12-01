package com.poyka.ripdpi.service.platform.network

import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpoch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Callback evidence only; no binder/default-VPN epochs and no invented initial Ready state. */
internal class CandidatePhysicalNetworkObserver<T : Any>(
    private val requireBlockedObservation: Boolean,
) {
    private data class Entry(
        val preferred: Boolean,
        var capabilities: String? = null,
        var links: String? = null,
        var usableCapabilities: Boolean = false,
        var usableLinks: Boolean = false,
        var blocked: Boolean?,
    )

    private var registration = 0L
    private var activeRegistration: Long? = null
    private val entries = linkedMapOf<T, Entry>()
    private var selected: T? = null
    private var defaultNetwork: T? = null
    private var callbackSelected: T? = null
    private val epoch = MutableStateFlow(0L)
    val changes = epoch.asStateFlow()

    @Synchronized fun beginRegistration(): Long {
        registration = Math.addExact(registration, 1)
        activeRegistration = registration
        defaultNetwork = null
        entries.clear()
        selected = null
        callbackSelected = null
        advance()
        return registration
    }

    @Synchronized fun endRegistration(expected: Long) {
        if (activeRegistration != expected) return
        activeRegistration = null
        defaultNetwork = null
        entries.clear()
        selected = null
        callbackSelected = null
        advance()
    }

    @Synchronized fun available(
        expected: Long,
        network: T,
        preferred: Boolean,
    ) {
        if (activeRegistration != expected) return
        advance()
        entries[network] = Entry(preferred, blocked = if (requireBlockedObservation) null else false)
        if (preferred || selected == null) selected = network
        if (preferred) callbackSelected = network
    }

    @Synchronized fun capabilities(
        expected: Long,
        network: T,
        fingerprint: String,
        usable: Boolean,
    ) {
        if (activeRegistration != expected) return
        val entry = entries[network]
        // Best-matching callbacks can repeat unchanged evidence after our own component changes.
        // Compare every stored field from this callback; legacy matching callbacks stay conservative.
        if (entry?.preferred == true && entry.capabilities == fingerprint && entry.usableCapabilities == usable) return
        advance()
        if (entry != null) {
            entry.capabilities = fingerprint
            entry.usableCapabilities = usable
        }
    }

    @Synchronized fun links(
        expected: Long,
        network: T,
        fingerprint: String,
        usable: Boolean,
    ) {
        if (activeRegistration != expected) return
        val entry = entries[network]
        if (entry?.preferred == true && entry.links == fingerprint && entry.usableLinks == usable) return
        advance()
        if (entry != null) {
            entry.links = fingerprint
            entry.usableLinks = usable
        }
    }

    @Synchronized fun blocked(
        expected: Long,
        network: T,
        blocked: Boolean,
    ) {
        if (activeRegistration != expected) return
        val entry = entries[network]
        if (entry?.preferred == true && entry.blocked == blocked) return
        advance()
        entry?.blocked = blocked
    }

    @Synchronized fun lost(
        expected: Long,
        network: T,
    ) {
        if (activeRegistration != expected) return
        advance()
        entries.remove(network)
        if (selected == network) selected = null
        if (callbackSelected == network) callbackSelected = null
    }

    @Synchronized fun defaultAvailable(
        expected: Long,
        network: T,
    ) {
        if (activeRegistration != expected || defaultNetwork == network) return
        updateDefault(network)
    }

    @Synchronized fun defaultLost(
        expected: Long,
        network: T,
    ) {
        if (activeRegistration != expected || defaultNetwork != network) return
        updateDefault(null)
    }

    private fun updateDefault(network: T?) {
        val before = selectedSnapshot()
        defaultNetwork = network
        if (before != selectedSnapshot()) advance()
    }

    /** Handover uses selected semantics; probe epochs still include all callback invalidations. */
    @Synchronized fun selectedSnapshot(): SelectedPhysicalNetwork<T>? {
        val current = activeRegistration ?: return null
        val network =
            when {
                entries.values.any { it.preferred } -> callbackSelected
                defaultNetwork in entries -> defaultNetwork
                else -> entries.keys.singleOrNull()
            }
        return entries[network]?.takeIf { it.ready() }?.let { entry ->
            SelectedPhysicalNetwork(
                current,
                checkNotNull(network),
                checkNotNull(entry.capabilities) + ":" + checkNotNull(entry.links),
            )
        }
    }

    @Synchronized fun capture(): CandidatePhysicalNetworkToken? {
        val current = activeRegistration ?: return null
        val usable =
            if (selected != null) {
                selected?.takeIf { entries[it]?.ready() == true }
            } else {
                entries.entries.firstOrNull { it.value.ready() }?.key
            }
        return usable?.let { network ->
            selected = network
            val entry = checkNotNull(entries[network])
            CandidatePhysicalNetworkToken(
                current,
                epoch.value,
                network,
                checkNotNull(entry.capabilities) + ":" + checkNotNull(entry.links),
            )
        }
    }

    private fun Entry.ready() =
        capabilities != null && links != null && usableCapabilities && usableLinks && blocked == false

    private fun advance() {
        epoch.value = Math.addExact(epoch.value, 1)
    }
}

internal data class SelectedPhysicalNetwork<T : Any>(
    val registration: Long,
    val network: T,
    val fingerprint: String,
) {
    override fun toString() = "SelectedPhysicalNetwork([REDACTED])"
}

/** Transient and redacted. Tokens compare full callback evidence, including external A→B→A. */
class CandidatePhysicalNetworkToken internal constructor(
    private val registration: Long,
    private val eventEpoch: Long,
    private val network: Any,
    private val fingerprint: String,
) : DiagnosticsNetworkEpoch {
    override fun equals(other: Any?): Boolean =
        other is CandidatePhysicalNetworkToken &&
            registration == other.registration && eventEpoch == other.eventEpoch && network == other.network &&
            fingerprint == other.fingerprint

    override fun hashCode(): Int = arrayOf(registration, eventEpoch, network, fingerprint).contentHashCode()

    override fun toString() = "CandidatePhysicalNetworkToken([REDACTED])"
}
