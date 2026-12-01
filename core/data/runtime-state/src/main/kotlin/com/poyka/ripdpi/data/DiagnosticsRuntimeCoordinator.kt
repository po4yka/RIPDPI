package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.network.VpnRouteCallbackState
import com.poyka.ripdpi.data.network.VpnRouteConsistency
import com.poyka.ripdpi.data.network.VpnRouteLifecycleState
import com.poyka.ripdpi.data.network.VpnRouteOwnerVerification
import com.poyka.ripdpi.data.status.RawPathExecutionResult

interface DiagnosticsRuntimeCoordinator {
    suspend fun runRawPathScan(block: suspend () -> Unit): RawPathExecutionResult

    suspend fun runAutomaticRawPathScan(block: suspend () -> Unit): RawPathExecutionResult

    suspend fun acquireInPathRouteLease(): InPathRouteLeaseAcquisition

    fun validateInPathRouteLease(lease: DiagnosticsInPathRouteLease): InPathRouteLeaseAcquisition.Unavailable?
}

sealed interface InPathRouteLeaseAcquisition {
    data class Acquired(
        val lease: DiagnosticsInPathRouteLease,
    ) : InPathRouteLeaseAcquisition

    data class Unavailable(
        val reason: InPathRouteUnavailableReason,
        val evidence: InPathRouteEvidenceAxes? = null,
    ) : InPathRouteLeaseAcquisition
}

enum class InPathRouteUnavailableReason {
    RuntimeAbsent,
    LeaseUnpublished,
    RouteGenerationMismatch,
    RouteEvidenceUnavailable,
    LeaseRevoked,
}

/** Only identifier-free enum axes; no endpoint, runtime identity or route revision. */
data class InPathRouteEvidenceAxes(
    val lifecycle: VpnRouteLifecycleState?,
    val callback: VpnRouteCallbackState,
    val ownerVerification: VpnRouteOwnerVerification,
    val consistency: VpnRouteConsistency,
    val forwardingTerminal: Boolean?,
)

data class DiagnosticsProxyCredentials(
    val username: String,
    val password: String,
) {
    init {
        require(username.isNotEmpty() && username.toByteArray().size <= MaxSocks5CredentialBytes) {
            "Diagnostics proxy username must fit SOCKS5 authentication bounds"
        }
        require(password.isNotEmpty() && password.toByteArray().size <= MaxSocks5CredentialBytes) {
            "Diagnostics proxy password must fit SOCKS5 authentication bounds"
        }
    }

    override fun toString(): String = "DiagnosticsProxyCredentials([REDACTED])"
}

data class DiagnosticsInPathRouteLease(
    val runtimeId: String,
    val routeGeneration: Long,
    val issuedRevision: Long?,
    val host: String,
    val port: Int,
    val credentials: DiagnosticsProxyCredentials,
    val unixPath: String? = null,
) {
    init {
        require(runtimeId.isNotBlank()) { "Diagnostics route runtimeId must not be blank" }
        require(issuedRevision == null || issuedRevision > 0) { "Diagnostics route revision must be positive" }
        require(routeGeneration > 0) { "Diagnostics route generation must be positive" }
        if (unixPath == null) {
            require(host == "127.0.0.1" || host == "::1") { "Diagnostics route must use a loopback listener" }
            require(port in 1..MaxTcpPort) { "Diagnostics route port must be valid" }
        } else {
            require(host.isEmpty() && port == 0) { "Diagnostics route must name one listener form" }
            require(unixPath.startsWith("/") && '\u0000' !in unixPath) {
                "Diagnostics route Unix path must be absolute"
            }
            require(unixPath.toByteArray().size < MaxUnixPathBytes) { "Diagnostics route Unix path is too long" }
        }
    }

    override fun toString(): String =
        "DiagnosticsInPathRouteLease(runtimeId=[REDACTED], " +
            "routeGeneration=$routeGeneration, host=$host, port=$port, credentials=[REDACTED])"
}

private const val MaxSocks5CredentialBytes = 255
private const val MaxTcpPort = 65_535
private const val MaxUnixPathBytes = 108
