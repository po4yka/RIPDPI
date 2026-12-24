package com.poyka.ripdpi.service.policy.requested

import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySnapshot
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySource
import com.poyka.ripdpi.service.session.ProxySessionSecretResolver

internal class RequestedRuntimePolicy(
    val preferences: RipDpiProxyPreferences,
    val destinationDigest: String,
    val hasAppRules: Boolean,
)

internal class RequestedRuntimePolicyCapture(
    private val routing: DestinationRoutingPolicySource,
    private val secrets: ProxySessionSecretResolver,
    private val packetBackend: PacketBackendRuntime,
) {
    suspend fun capture(
        settings: AppSettings,
        awg: AwgActivationRequest?,
    ): RequestedRuntimePolicy {
        val destination =
            when (val snapshot = routing.snapshot()) {
                is DestinationRoutingPolicySnapshot.Available -> {
                    snapshot.policy
                }

                is DestinationRoutingPolicySnapshot.Unavailable -> {
                    error(
                        "Destination routing policy is unavailable: ${snapshot.reason}",
                    )
                }
            }
        val preferences: RipDpiProxyPreferences =
            if (settings.enableCmdSettings && awg == null && packetBackend.acceptsCommandLine(settings.cmdArgs)) {
                RipDpiProxyCmdPreferences(
                    settings.cmdArgs,
                    hostAutolearnStorePath = null,
                    runtimeContext = null,
                    destinationRouting = destination,
                )
            } else {
                RipDpiProxyUIPreferences.fromSettings(
                    settings,
                    destinationRouting = destination,
                    packetBackendRequested = packetBackend.allowsExternalOperations(settings),
                    awg = awg,
                    workerBearer = secrets.currentBearer(settings),
                )
            }
        return RequestedRuntimePolicy(
            preferences,
            destination.canonicalDigest,
            destination.rules.any { it.appTags.isNotEmpty() },
        )
    }
}
