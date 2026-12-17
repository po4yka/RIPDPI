package com.poyka.ripdpi.proxyimport

import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.proxyimport.read.isWithinImportTextLimit
import com.poyka.ripdpi.proxyimport.read.isWithinLocalBundleLimit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Process-local hand-off for credential-bearing profile imports.
 *
 * Security properties:
 *
 * - Navigation and forwarding intents carry only the opaque token returned by [stage].
 * - Profiles are claimed once and never written to Android saved-state surfaces.
 * - Losing the process also loses pending imports; an import can always be initiated again.
 */
internal class PendingProxyImportStore(
    private val capacity: Int = DefaultCapacity,
    private val ttlNanos: Long = DefaultTtlNanos,
    private val nanoTime: () -> Long,
    private val expiryScope: CoroutineScope? = null,
) {
    private data class Entry(
        val payload: Payload,
        val expiresAtNanos: Long,
    )

    private sealed interface Payload {
        data class Profile(
            val value: ProxyProfile,
        ) : Payload

        data class Subscription(
            val value: PendingSubscriptionImportRequest,
        ) : Payload

        data class AmneziaWgConf(
            val value: String,
        ) : Payload
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    init {
        require(capacity > 0) { "capacity must be positive" }
        require(ttlNanos > 0) { "ttlNanos must be positive" }
    }

    fun stage(profile: ProxyProfile): String = stagePayload(Payload.Profile(profile))

    fun stageSubscription(request: PendingSubscriptionImportRequest): String? {
        if (!request.isBounded()) return null
        return stagePayload(Payload.Subscription(request))
    }

    /**
     * Stages an AmneziaWG `.conf` text; it carries the private key, so it never rides a nav
     * argument. Empty text is staged so the editor can report an unreadable file.
     */
    fun stageAmneziaWgConf(conf: String): String? {
        if (!isWithinImportTextLimit(conf)) return null
        return stagePayload(Payload.AmneziaWgConf(conf))
    }

    private fun stagePayload(payload: Payload): String =
        synchronized(lock) {
            val now = nanoTime()
            pruneExpired(now)
            while (entries.size >= capacity) {
                entries.remove(entries.keys.first())
            }
            UUID.randomUUID().toString().also { token ->
                entries[token] = Entry(payload = payload, expiresAtNanos = now + ttlNanos)
                expiryScope?.launch {
                    delay((ttlNanos / NanosPerMillisecond).coerceAtLeast(1L))
                    discardIfExpired(token)
                }
            }
        }

    fun claim(token: String): ProxyProfile? {
        if (!token.isOpaqueImportToken()) return null
        return synchronized(lock) {
            val now = nanoTime()
            pruneExpired(now)
            (entries.remove(token)?.payload as? Payload.Profile)?.value
        }
    }

    fun claimSubscription(token: String): PendingSubscriptionImportRequest? {
        if (!token.isOpaqueImportToken()) return null
        return synchronized(lock) {
            val now = nanoTime()
            pruneExpired(now)
            (entries.remove(token)?.payload as? Payload.Subscription)?.value
        }
    }

    fun claimAmneziaWgConf(token: String): String? {
        if (!token.isOpaqueImportToken()) return null
        return synchronized(lock) {
            val now = nanoTime()
            pruneExpired(now)
            (entries.remove(token)?.payload as? Payload.AmneziaWgConf)?.value
        }
    }

    fun contains(token: String): Boolean {
        if (!token.isOpaqueImportToken()) return false
        return synchronized(lock) {
            pruneExpired(nanoTime())
            token in entries
        }
    }

    private fun pruneExpired(nowNanos: Long) {
        entries.entries.removeAll { (_, entry) -> nowNanos >= entry.expiresAtNanos }
    }

    private fun discardIfExpired(token: String) {
        synchronized(lock) {
            entries[token]?.takeIf { nanoTime() >= it.expiresAtNanos }?.let { entries.remove(token) }
        }
    }

    companion object {
        private const val DefaultCapacity = 4
        private const val DefaultTtlNanos = 5L * 60L * 1_000_000_000L
        private const val NanosPerMillisecond = 1_000_000L
        internal const val OpaqueTokenLength = 36
        internal const val MaxAmneziaWgConfBytes = 64 * 1024
        private val processExpiryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Single store shared by activities, navigation, and destination ViewModels. */
        val process: PendingProxyImportStore =
            PendingProxyImportStore(nanoTime = SystemAppClock::nanoTime, expiryScope = processExpiryScope)
    }
}

data class PendingSubscriptionImportRequest(
    val url: String,
    val name: String,
    val bootstrap: Boolean,
    /** RIPDPI bundle JSON the user holds locally; set only with an empty [url]. */
    val bundle: String? = null,
) {
    fun isBounded(): Boolean =
        name.toByteArray(Charsets.UTF_8).size <= MaxSubscriptionNameBytes &&
            if (bundle != null) {
                url.isEmpty() && !bootstrap && isWithinLocalBundleLimit(bundle)
            } else {
                url.startsWith("https://", ignoreCase = true) &&
                    url.toByteArray(Charsets.UTF_8).size in 1..MaxSubscriptionUrlBytes
            }

    // The URL usually carries the subscription access token.
    override fun toString(): String = "PendingSubscriptionImportRequest(url=<redacted>, bootstrap=$bootstrap)"

    private companion object {
        const val MaxSubscriptionUrlBytes = 8 * 1024
        const val MaxSubscriptionNameBytes = 256
    }
}

private fun String.isOpaqueImportToken(): Boolean =
    length == PendingProxyImportStore.OpaqueTokenLength && runCatching { UUID.fromString(this) }.isSuccess
