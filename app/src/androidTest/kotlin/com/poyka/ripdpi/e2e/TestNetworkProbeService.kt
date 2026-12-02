package com.poyka.ripdpi.e2e

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import com.poyka.ripdpi.e2e.network.transportTransaction

internal const val TestNetworkProbeServiceClassName = "com.poyka.ripdpi.e2e.TestNetworkProbeService"
internal const val TestNetworkProbeServiceDescriptor = "com.poyka.ripdpi.e2e.TestNetworkProbeService"
internal const val TestNetworkProbeDnsTransactionCode = IBinder.FIRST_CALL_TRANSACTION
internal const val TestNetworkProbeAwaitVpnTransactionCode = IBinder.FIRST_CALL_TRANSACTION + 1
internal const val TestNetworkProbeIsVpnTransactionCode = IBinder.FIRST_CALL_TRANSACTION + 2
internal const val TestNetworkProbeAwaitNonVpnTransactionCode = IBinder.FIRST_CALL_TRANSACTION + 3
internal const val TestNetworkProbeTransportTransactionCode = IBinder.FIRST_CALL_TRANSACTION + 4
private const val ExpectedProbeCallerPackage = "com.poyka.ripdpi"
private const val DefaultNetworkPollIntervalMs = 25L
private const val StableDefaultNetworkObservationMs = 100L

class TestNetworkProbeService : Service() {
    private val binder =
        object : Binder() {
            override fun onTransact(
                code: Int,
                data: Parcel,
                reply: Parcel?,
                flags: Int,
            ): Boolean {
                if (
                    reply == null ||
                    (
                        code != TestNetworkProbeDnsTransactionCode &&
                            code != TestNetworkProbeAwaitVpnTransactionCode &&
                            code != TestNetworkProbeIsVpnTransactionCode &&
                            code != TestNetworkProbeAwaitNonVpnTransactionCode &&
                            code != TestNetworkProbeTransportTransactionCode
                    )
                ) {
                    return super.onTransact(code, data, reply, flags)
                }
                if (!isExpectedCaller(Binder.getCallingUid())) {
                    throw SecurityException("Test network probe rejected an unexpected caller")
                }

                data.enforceInterface(TestNetworkProbeServiceDescriptor)
                if (code == TestNetworkProbeTransportTransactionCode) {
                    val operation = requireNotNull(data.readString())
                    val id = requireNotNull(data.readString())
                    val size = data.readInt()
                    val seconds = data.readInt()
                    val port = data.readInt()
                    val identity = clearCallingIdentity()
                    val result =
                        try {
                            transportTransaction(operation, id, size, seconds, port)
                        } finally {
                            restoreCallingIdentity(identity)
                        }
                    reply.writeNoException()
                    reply.writeBundle(result)
                    return true
                }
                if (code == TestNetworkProbeAwaitVpnTransactionCode) {
                    val timeoutMs = data.readInt()
                    reply.writeNoException()
                    reply.writeInt(if (awaitVpnDefaultNetwork(timeoutMs.toLong())) 1 else 0)
                    return true
                }
                if (code == TestNetworkProbeIsVpnTransactionCode) {
                    reply.writeNoException()
                    reply.writeInt(if (isVpnDefaultNetwork()) 1 else 0)
                    return true
                }
                if (code == TestNetworkProbeAwaitNonVpnTransactionCode) {
                    val timeoutMs = data.readInt()
                    reply.writeNoException()
                    reply.writeInt(if (awaitNonVpnDefaultNetwork(timeoutMs.toLong())) 1 else 0)
                    return true
                }
                val request =
                    Intent(ActionProbeDns).apply {
                        putExtra(ExtraHost, data.readString())
                        putExtra(ExtraPort, data.readInt())
                        putExtra(ExtraReadTimeoutMs, data.readInt())
                        putExtra(ExtraQueryHost, data.readString())
                        putExtra(ExtraDnsQueryType, data.readInt())
                        putExtra(ExtraDnsTransport, data.readString())
                        putExtra(ExtraProbeSignalId, data.readString())
                        putExtras(
                            Bundle().apply {
                                putBinder(ExtraProbeSignalBinder, data.readStrongBinder())
                            },
                        )
                    }
                val extras = Bundle()
                extras.putInt(ExtraProbePid, Process.myPid())
                extras.putInt(ExtraProbeUid, Process.myUid())
                val callingIdentity = clearCallingIdentity()
                val resultCode =
                    try {
                        try {
                            TestNetworkProbeReceiver().runDnsProbe(request, extras, this@TestNetworkProbeService)
                            Activity.RESULT_OK
                        } catch (error: Throwable) {
                            extras.putBoolean(ExtraOk, false)
                            extras.putString(ExtraErrorClass, error.javaClass.name)
                            extras.putString(ExtraErrorMessage, error.message)
                            Activity.RESULT_CANCELED
                        }
                    } finally {
                        restoreCallingIdentity(callingIdentity)
                    }

                reply.writeNoException()
                reply.writeInt(resultCode)
                reply.writeBundle(extras)
                return true
            }
        }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun awaitVpnDefaultNetwork(timeoutMs: Long): Boolean =
        awaitStableDefaultNetwork(timeoutMs, requireVpn = true)

    private fun awaitNonVpnDefaultNetwork(timeoutMs: Long): Boolean =
        awaitStableDefaultNetwork(timeoutMs, requireVpn = false)

    private fun awaitStableDefaultNetwork(
        timeoutMs: Long,
        requireVpn: Boolean,
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var matchedAt = 0L
        while (SystemClock.elapsedRealtime() < deadline) {
            val now = SystemClock.elapsedRealtime()
            val matches = if (requireVpn) isVpnDefaultNetwork() else isNonVpnDefaultNetwork()
            if (matches) {
                if (matchedAt == 0L) {
                    matchedAt = now
                } else if (now - matchedAt >= StableDefaultNetworkObservationMs) {
                    return true
                }
            } else {
                matchedAt = 0L
            }
            Thread.sleep(DefaultNetworkPollIntervalMs)
        }
        return false
    }

    private fun isVpnDefaultNetwork(): Boolean {
        val connectivityManager = getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
        return capabilities != null &&
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    }

    private fun isNonVpnDefaultNetwork(): Boolean {
        val connectivityManager = getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
        return isUsableNonVpnDefaultNetwork(
            capabilitiesPresent = capabilities != null,
            hasVpnTransport = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            hasNotVpnCapability =
                capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true,
        )
    }

    private fun isExpectedCaller(callingUid: Int): Boolean {
        val callerPackages = packageManager.getPackagesForUid(callingUid) ?: return false
        var expectedPackageFound = false
        for (callerPackage in callerPackages) {
            if (ExpectedProbeCallerPackage.equals(callerPackage)) {
                expectedPackageFound = true
                break
            }
        }
        return expectedPackageFound &&
            packageManager.checkSignatures(callingUid, applicationInfo.uid) == PackageManager.SIGNATURE_MATCH
    }
}

internal fun isUsableNonVpnDefaultNetwork(
    capabilitiesPresent: Boolean,
    hasVpnTransport: Boolean,
    hasNotVpnCapability: Boolean,
): Boolean = capabilitiesPresent && !hasVpnTransport && hasNotVpnCapability
