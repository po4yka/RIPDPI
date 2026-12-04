package com.poyka.ripdpi.service.check.tlsfallback

import android.content.Context
import android.net.ConnectivityManager
import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.data.network.NumericIp
import com.poyka.ripdpi.service.check.nodecheck.canonicalNodeAddress
import com.poyka.ripdpi.service.check.nodecheck.canonicalNodeServerName
import com.poyka.ripdpi.service.check.nodecheck.nodeNetworkType
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

class TlsFallbackNetworkUnavailable : IOException()

class TlsFallbackRunner
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val protection: ActiveProtectSocketPathProvider,
    ) {
        suspend fun measure(
            address: String,
            port: Int,
            serverName: String,
        ): TlsFallbackReport =
            withContext(Dispatchers.IO) {
                val canonicalAddress = requireNotNull(canonicalNodeAddress(address))
                val ip = requireNotNull(NumericIp.parseAddress(canonicalAddress)).toInetAddress()
                val name = requireNotNull(canonicalNodeServerName(serverName))
                require(port in 1..MaxPort)
                val manager = context.getSystemService(ConnectivityManager::class.java)
                val network = manager.activeNetwork ?: throw TlsFallbackNetworkUnavailable()
                protection.captureDirectProbe().use { lease ->
                    if (lease.socketProtection != RelaySocketProtection.Inactive) throw TlsFallbackNetworkUnavailable()

                    fun checkNetwork() {
                        val direct = manager.getNetworkCapabilities(network)?.nodeNetworkType()
                        if (!lease.isCurrent() || manager.activeNetwork != network || direct == null) {
                            throw TlsFallbackNetworkUnavailable()
                        }
                    }
                    checkNetwork()
                    measureTlsFallback(ip, port, name) { socket ->
                        checkNetwork()
                        network.bindSocket(socket)
                    }.also { checkNetwork() }
                }
            }

        private companion object {
            const val MaxPort = 65_535
        }
    }
