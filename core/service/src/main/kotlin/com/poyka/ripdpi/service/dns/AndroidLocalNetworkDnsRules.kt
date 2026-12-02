package com.poyka.ripdpi.service.dns

import android.content.Context
import android.content.SharedPreferences
import android.net.Network
import com.poyka.ripdpi.data.dns.LocalNetworkDnsRules
import com.poyka.ripdpi.data.dns.LocalNetworkDnsState
import com.poyka.ripdpi.data.dns.LocalNetworkHostResolver
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

private const val ScopeKeys = "scope_keys"
private const val MaxConcurrentLookups = 2
private const val LookupTimeoutMillis = 2_000L

@Singleton
internal class AndroidLocalNetworkDnsRules(
    private val selection: LocalDnsSelection,
    private val preferences: SharedPreferences,
    private val lookup: (Network, String) -> Array<String>,
    private val timeoutMillis: Long = LookupTimeoutMillis,
) : LocalNetworkDnsRules,
    LocalNetworkHostResolver {
    @Inject
    constructor(
        selection: AndroidLocalDnsNetwork,
        @ApplicationContext context: Context,
    ) : this(
        selection,
        context.getSharedPreferences("local_network_dns", Context.MODE_PRIVATE),
        { network, host -> network.getAllByName(host).mapNotNull { it.hostAddress }.toTypedArray() },
    )

    private val revision = MutableStateFlow(0L)
    private val subscribers = AtomicInteger()
    private val workers =
        ThreadPoolExecutor(0, MaxConcurrentLookups, 30L, TimeUnit.SECONDS, SynchronousQueue()) { task ->
            Thread(task, "local-network-dns").apply { isDaemon = true }
        }

    override val state: Flow<LocalNetworkDnsState> =
        combine(selection.changes, revision) { _, _ ->
            currentNetwork()?.let { network ->
                LocalNetworkDnsState(
                    network.scopeKey,
                    isEnabled(network.scopeKey),
                    network.resolver,
                    wifiAvailable = true,
                )
            } ?: LocalNetworkDnsState(wifiAvailable = selection.wifiAvailable())
        }.distinctUntilChanged()
            .onStart {
                subscribers.incrementAndGet()
            }.onCompletion {
                if (subscribers.decrementAndGet() == 0 &&
                    preferences.getStringSet(ScopeKeys, emptySet()).isNullOrEmpty()
                ) {
                    selection.refresh()
                }
            }.flowOn(Dispatchers.IO)

    override fun refresh() = selection.refresh()

    override suspend fun setEnabled(
        scopeKey: String,
        enabled: Boolean,
    ) = withContext(Dispatchers.IO) {
        synchronized(this@AndroidLocalNetworkDnsRules) {
            if (currentNetwork()?.scopeKey == scopeKey) {
                val updated = preferences.getStringSet(ScopeKeys, emptySet()).orEmpty().toMutableSet()
                val changed = if (enabled) updated.add(scopeKey) else updated.remove(scopeKey)
                if (changed) {
                    preferences.edit().putStringSet(ScopeKeys, updated).apply()
                    revision.value++
                }
            }
        }
    }

    override fun resolveLocalNetworkHost(host: String): Array<String> {
        val work =
            try {
                workers.submit<Array<String>> {
                    resolveOnCurrentUnderlay(::allowedNetwork) { lease ->
                        if (Thread.currentThread().isInterrupted) emptyArray() else lookup(lease.network, host)
                    } ?: emptyArray()
                }
            } catch (_: RejectedExecutionException) {
                return emptyArray()
            }
        return try {
            work.get(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            work.cancel(true)
            emptyArray()
        } catch (_: ExecutionException) {
            emptyArray()
        } catch (_: InterruptedException) {
            work.cancel(true)
            Thread.currentThread().interrupt()
            emptyArray()
        }
    }

    private fun allowedNetwork(): ResolverUnderlaySnapshot<LocalDnsNetwork>? {
        val expected = revision.value
        if (preferences.getStringSet(ScopeKeys, emptySet()).isNullOrEmpty()) return null
        val current = currentNetwork(waitForIdentity = true)
        return synchronized(this) {
            current
                ?.takeIf {
                    expected == revision.value && isEnabled(it.scopeKey)
                }?.let { ResolverUnderlaySnapshot(it, expected) }
        }
    }

    private fun currentNetwork(waitForIdentity: Boolean = false): LocalDnsNetwork? =
        try {
            selection.current(waitForIdentity)
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

    private fun isEnabled(key: String): Boolean = preferences.getStringSet(ScopeKeys, emptySet())?.contains(key) == true
}

@Module
@InstallIn(SingletonComponent::class)
internal interface LocalNetworkDnsModule {
    @Binds
    fun rules(impl: AndroidLocalNetworkDnsRules): LocalNetworkDnsRules

    @Binds
    fun resolver(impl: AndroidLocalNetworkDnsRules): LocalNetworkHostResolver
}
