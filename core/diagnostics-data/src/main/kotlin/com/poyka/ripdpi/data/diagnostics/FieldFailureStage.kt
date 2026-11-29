package com.poyka.ripdpi.data.diagnostics

const val ClientFieldReportContractVersion = 2

enum class FieldFailureStage(
    val wireValue: String,
) {
    Dns("dns"),
    TcpConnect("tcp_connect"),
    TcpReset("tcp_reset"),
    TlsHandshake("tls_handshake"),
    RealityAuth("reality_auth"),
    QuicHandshake("quic_handshake"),
    ProxyAuth("proxy_auth"),
    ProtocolError("protocol_error"),
    IdleTimeout("idle_timeout"),
    Throttled("throttled"),
    PostHandshakeStall("post_handshake_stall"),
    Unknown("unknown"),
    ;

    companion object {
        fun fromWireValue(value: String): FieldFailureStage? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class FieldStallDirection(
    val wireValue: String,
) {
    Download("download"),
    Upload("upload"),
    ;

    companion object {
        fun fromWireValue(value: String): FieldStallDirection? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class FieldStallEndMode(
    val wireValue: String,
) {
    Silence("silence"),
    Rst("rst"),
    Fin("fin"),
    ;

    companion object {
        fun fromWireValue(value: String): FieldStallEndMode? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class FieldStallBytesBucket(
    val wireValue: String,
) {
    Lt16k("lt_16k"),
    From16kTo20k("16k_to_20k"),
    From20kTo64k("20k_to_64k"),
    Ge64k("ge_64k"),
    ;

    companion object {
        private const val Bytes16k = 16_384L
        private const val Bytes20k = 20_480L
        private const val Bytes64k = 65_536L

        fun fromBytes(bytes: Long): FieldStallBytesBucket =
            when {
                bytes < Bytes16k -> Lt16k
                bytes < Bytes20k -> From16kTo20k
                bytes < Bytes64k -> From20kTo64k
                else -> Ge64k
            }

        fun fromWireValue(value: String): FieldStallBytesBucket? = entries.firstOrNull { it.wireValue == value }
    }
}

data class FieldStall(
    val direction: FieldStallDirection,
    val endMode: FieldStallEndMode,
    val bytesBucket: FieldStallBytesBucket,
)

fun nativeFieldFailureStage(
    failureClass: String,
    failureStage: String?,
): FieldFailureStage =
    if (failureClass == SilentDropCode) {
        failureStage?.let(SilentDropStageByNativeStage::get) ?: FieldFailureStage.Unknown
    } else {
        StageByNativeClass[failureClass] ?: FieldFailureStage.Unknown
    }

private const val SilentDropCode = "silent_drop"

private val StageByNativeClass =
    mapOf(
        "unknown" to FieldFailureStage.Unknown,
        "dns_tampering" to FieldFailureStage.Dns,
        "dns_resolution_failure" to FieldFailureStage.Dns,
        "tcp_reset" to FieldFailureStage.TcpReset,
        "tls_alert" to FieldFailureStage.TlsHandshake,
        "http_blockpage" to FieldFailureStage.ProtocolError,
        "quic_breakage" to FieldFailureStage.QuicHandshake,
        "redirect" to FieldFailureStage.ProtocolError,
        "tls_handshake_failure" to FieldFailureStage.TlsHandshake,
        "connect_failure" to FieldFailureStage.TcpConnect,
        "strategy_execution_failure" to FieldFailureStage.Unknown,
        "connection_freeze" to FieldFailureStage.IdleTimeout,
        "capability_skipped" to FieldFailureStage.Unknown,
        "tuic_version_unsupported" to FieldFailureStage.ProtocolError,
        "shadowtls_version_mismatch" to FieldFailureStage.ProtocolError,
        "ip_block_suspect" to FieldFailureStage.TcpConnect,
        "masque_h3_tcp_unsupported" to FieldFailureStage.ProtocolError,
        "confirm_good_dpi_suspected" to FieldFailureStage.IdleTimeout,
    )

private val SilentDropStageByNativeStage =
    mapOf(
        "dns" to FieldFailureStage.Dns,
        "connect" to FieldFailureStage.TcpConnect,
        "first_write" to FieldFailureStage.IdleTimeout,
        "first_response" to FieldFailureStage.IdleTimeout,
        "tls_handshake" to FieldFailureStage.TlsHandshake,
        "http_response" to FieldFailureStage.IdleTimeout,
        "quic_probe" to FieldFailureStage.QuicHandshake,
        "diagnostic" to FieldFailureStage.Unknown,
        "relay" to FieldFailureStage.IdleTimeout,
        "post_handshake" to FieldFailureStage.IdleTimeout,
    )
