package com.poyka.ripdpi.e2e.network

import android.os.Bundle
import com.poyka.ripdpi.e2e.ExtraBoundDevice
import com.poyka.ripdpi.e2e.ExtraErrno
import com.poyka.ripdpi.e2e.ExtraFailureKind
import com.poyka.ripdpi.e2e.ExtraFailureStage
import com.poyka.ripdpi.e2e.ExtraLocalAddress
import com.poyka.ripdpi.e2e.ExtraLocalPort
import com.poyka.ripdpi.e2e.ExtraOk
import com.poyka.ripdpi.e2e.ExtraResponse
import java.nio.charset.StandardCharsets

internal object TestSocketBinder {
    private const val ResultOk = 0
    private const val ResultResponse = 1
    private const val ResultBoundDevice = 2
    private const val ResultFailureKind = 3
    private const val ResultErrno = 4
    private const val ResultLocalPort = 5
    private const val ResultFailureStage = 6
    private const val ResultLocalAddress = 7
    private const val ResultWidth = 8

    private const val ExtraOk = "ok"
    private const val ExtraResponse = "response"
    private const val ExtraBoundDevice = "bound_device"
    private const val ExtraFailureKind = "failure_kind"
    private const val ExtraErrno = "errno"
    private const val ExtraLocalPort = "local_port"
    private const val ExtraFailureStage = "failure_stage"
    private const val ExtraLocalAddress = "local_address"

    init {
        System.loadLibrary("test_socket_binder")
    }

    fun tcpRoundTrip(
        host: String,
        port: Int,
        payload: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        device: String,
        extras: Bundle,
    ) = writeResult(
        extras,
        nativeTcpRoundTrip(
            host,
            port,
            payload.utf8Bytes(),
            connectTimeoutMs,
            readTimeoutMs,
            device.utf8Bytes(),
        ),
    )

    fun udpRoundTrip(
        host: String,
        port: Int,
        payload: String,
        timeoutMs: Int,
        device: String,
        extras: Bundle,
    ) = writeResult(
        extras,
        nativeUdpRoundTrip(host, port, payload.utf8Bytes(), timeoutMs, device.utf8Bytes()),
    )

    fun dnsRoundTrip(
        host: String,
        port: Int,
        query: ByteArray,
        timeoutMs: Int,
        device: String,
        extras: Bundle,
    ) = writeResult(
        extras,
        nativeDnsRoundTrip(host, port, query, timeoutMs, device.utf8Bytes()),
    )

    fun icmpEcho(
        host: String,
        payload: String,
        timeoutMs: Int,
        device: String?,
        extras: Bundle,
    ) {
        require(payload.isNotEmpty() && payload.length <= 512 && payload.all { it.code in 0x21..0x7e }) {
            "ICMP probe payload must be 1..512 printable ASCII characters"
        }
        writeResult(
            extras,
            nativeIcmpEcho(host, payload.utf8Bytes(), timeoutMs, device?.utf8Bytes()),
        )
    }

    private fun String.utf8Bytes(): ByteArray {
        val encoded = StandardCharsets.UTF_8.encode(this)
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return bytes
    }

    private fun writeResult(
        extras: Bundle,
        result: Array<String>?,
    ) {
        check(result?.size == ResultWidth) { "Unexpected native socket probe result width" }
        extras.putBoolean(ExtraOk, java.lang.Boolean.parseBoolean(result[ResultOk]))
        extras.putStringOrSkip(ExtraResponse, result[ResultResponse])
        extras.putStringOrSkip(ExtraBoundDevice, result[ResultBoundDevice])
        extras.putStringOrSkip(ExtraFailureKind, result[ResultFailureKind])
        extras.putIntOrSkip(ExtraErrno, result[ResultErrno])
        extras.putIntOrSkip(ExtraLocalPort, result[ResultLocalPort])
        extras.putStringOrSkip(ExtraFailureStage, result[ResultFailureStage])
        extras.putStringOrSkip(ExtraLocalAddress, result[ResultLocalAddress])
    }

    private fun Bundle.putStringOrSkip(
        key: String,
        value: String?,
    ) {
        if (value != null) {
            putString(key, value)
        }
    }

    private fun Bundle.putIntOrSkip(
        key: String,
        value: String?,
    ) {
        if (value != null) {
            putInt(key, Integer.parseInt(value))
        }
    }

    @JvmStatic
    private external fun nativeTcpRoundTrip(
        host: String,
        port: Int,
        payload: ByteArray,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        deviceUtf8: ByteArray,
    ): Array<String>?

    @JvmStatic
    private external fun nativeUdpRoundTrip(
        host: String,
        port: Int,
        payload: ByteArray,
        timeoutMs: Int,
        deviceUtf8: ByteArray,
    ): Array<String>?

    @JvmStatic
    private external fun nativeDnsRoundTrip(
        host: String,
        port: Int,
        query: ByteArray,
        timeoutMs: Int,
        deviceUtf8: ByteArray,
    ): Array<String>?

    @JvmStatic
    private external fun nativeIcmpEcho(
        host: String,
        payload: ByteArray,
        timeoutMs: Int,
        deviceUtf8: ByteArray?,
    ): Array<String>?
}
