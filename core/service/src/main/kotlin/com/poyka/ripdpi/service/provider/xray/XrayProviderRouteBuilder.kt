package com.poyka.ripdpi.service.provider.xray

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.xray.ProviderRoute
import com.poyka.ripdpi.data.network.NumericIp
import com.poyka.ripdpi.data.profile.xray.VpnProviderKind
import com.poyka.ripdpi.data.profile.xray.XrayConfigValidationFinding
import com.poyka.ripdpi.data.profile.xray.XrayProviderConfig
import com.poyka.ripdpi.data.xray.XrayConfigRenderer
import com.poyka.ripdpi.data.xray.XrayProfile
import com.poyka.ripdpi.data.xray.XrayProviderBuildInfo
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

/**
 * Builds the [ProviderRoute] and the rendered xray-core JSON config for the
 * active Xray provider session, from one recovered durable profile snapshot.
 *
 * ### Secret discipline
 * The rendered config is secret-bearing (it embeds the VLESS UUID and REALITY
 * keys reconstituted from the Keystore secret half). This builder therefore:
 * - NEVER puts the rendered config into a [Rejected] result or any thrown
 *   message — a rejection carries only the typed [XrayConfigValidationFinding]
 *   list (already free of config content).
 * - Returns the rendered config as an opaque string only inside [Resolved], to
 *   be handed straight to [com.poyka.ripdpi.core.xray.RipDpiXrayRuntime.start] and
 *   never retained, logged, or telemetered.
 *
 * The route's inbound port is taken from the profile's local inbound so the
 * tunnel upstream ([com.poyka.ripdpi.core.xray.XrayTunnelHandoff]) and the rendered
 * inbound always agree.
 */
internal class XrayProviderRouteBuilder(
    private val resolveEndpoint: suspend (String) -> List<String>,
    private val renderer: XrayConfigRenderer = XrayConfigRenderer(),
    private val upstreamTag: String = XrayProviderBuildInfo.upstreamTag,
) {
    // Deterministic, default-preserving JSON so the rendered config matches what
    // the validator consumed; no pretty-print to keep the wire payload compact.
    // Reuse the centralized instance per the serialization-source rule.
    private val configJson = RipDpiEncodeDefaultsJson

    sealed interface Result {
        /**
         * Route + rendered (secret-bearing) config ready for the orchestrator.
         *
         * @property route the provider route (kind + inbound port + topology).
         * @property renderedConfig opaque secret-bearing JSON; do not log/retain.
         */
        data class Resolved(
            val route: ProviderRoute,
            val renderedConfig: String,
        ) : Result

        /** Profile present but config rejected; carries only typed findings. */
        data class Rejected(
            val findings: List<XrayConfigValidationFinding>,
            val testError: String? = null,
        ) : Result

        /** No durable profile was present in the selected snapshot. */
        data object NoProfile : Result
    }

    /**
     * Render and validate [profile] after releasing the journal read lock.
     * Return a [Result]. Suspends only for relay endpoint bootstrap;
     * rendering is pure. An invalid config is reported as findings, never as a renderable or
     * thrown secret.
     */
    suspend fun build(
        profile: XrayProfile?,
        inboundCredentials: LocalSocksCredentials,
    ): Result {
        if (profile == null) return Result.NoProfile
        // Validate before any DNS I/O; use a transient copy so durable identity never changes.
        val initial = render(profile, inboundCredentials)
        val rendered =
            if (initial is XrayConfigRenderer.Result.Success && !isNumeric(profile.outbound.serverAddress)) {
                val addresses = resolveEndpoint(profile.outbound.serverAddress).filter(::isNumeric).distinct()
                check(addresses.isNotEmpty()) { "Xray relay bootstrap returned no numeric address" }
                currentCoroutineContext().ensureActive()
                val address = addresses.singleOrNull()
                val prepared = withEndpointIdentity(profile, address ?: profile.outbound.serverAddress)
                render(prepared, inboundCredentials, if (address == null) addresses else emptyList())
            } else {
                initial
            }
        return when (rendered) {
            is XrayConfigRenderer.Result.Success -> {
                Result.Resolved(
                    route = routeFor(profile),
                    renderedConfig = serialize(rendered.config),
                )
            }

            is XrayConfigRenderer.Result.Rejected -> {
                Result.Rejected(
                    findings = rendered.validationErrors.map(XrayConfigValidationFinding::from),
                    testError = rendered.testError,
                )
            }
        }
    }

    /** The local inbound requires [inboundCredentials]: every installed app can reach loopback. */
    private fun render(
        profile: XrayProfile,
        inboundCredentials: LocalSocksCredentials,
        addresses: List<String> = emptyList(),
    ): XrayConfigRenderer.Result =
        renderer.render(
            profile,
            upstreamTag = upstreamTag,
            inboundUsername = inboundCredentials.username,
            inboundPassword = inboundCredentials.password,
            relayAddresses = addresses,
        )

    private fun withEndpointIdentity(
        profile: XrayProfile,
        endpoint: String,
    ): XrayProfile {
        val outbound = profile.outbound
        val original = outbound.serverAddress
        val tls =
            if (outbound.security == XrayProfile.Security.TLS) {
                (outbound.tls ?: XrayProfile.Tls(serverName = original)).let {
                    if (it.serverName.isBlank()) it.copy(serverName = original) else it
                }
            } else {
                outbound.tls
            }
        val reality = outbound.reality?.let { if (it.serverName.isBlank()) it.copy(serverName = original) else it }
        val serverName =
            when (outbound.security) {
                XrayProfile.Security.TLS -> tls?.serverName
                XrayProfile.Security.REALITY -> reality?.serverName
            } ?: original
        val xhttp =
            outbound.xhttp?.let {
                if (it.host.isBlank()) it.copy(host = serverName) else it
            }
        return profile.copy(
            outbound = outbound.copy(serverAddress = endpoint, tls = tls, reality = reality, xhttp = xhttp),
        )
    }

    private fun isNumeric(host: String): Boolean = NumericIp.parseAddress(host) != null

    private fun routeFor(profile: XrayProfile): ProviderRoute =
        ProviderRoute(
            kind = VpnProviderKind.Xray,
            xrayConfig = XrayProviderConfig(localInboundPort = profile.inbound.port),
        )

    private fun serialize(config: JsonObject): String = configJson.encodeToString(JsonObject.serializer(), config)
}
