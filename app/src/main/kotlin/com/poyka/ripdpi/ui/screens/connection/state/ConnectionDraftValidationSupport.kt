package com.poyka.ripdpi.ui.screens.connection.state

import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.NativeMieruMultiplexingLevels
import com.poyka.ripdpi.data.NativeMieruProtocols
import com.poyka.ripdpi.data.RelayCloudflareTunnelModePublishLocalOrigin
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindMieru
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindObfs4
import com.poyka.ripdpi.data.RelayKindShadowTlsV3
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindSnell
import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.RelayKindSsh
import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindTuicV5
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayKindWebTunnel
import com.poyka.ripdpi.data.RelayMasqueAuthModeBearer
import com.poyka.ripdpi.data.RelayMasqueAuthModeCloudflareMtls
import com.poyka.ripdpi.data.RelayMasqueAuthModeNone
import com.poyka.ripdpi.data.RelayMasqueAuthModePreshared
import com.poyka.ripdpi.data.RelayMasqueAuthModePrivacyPass
import com.poyka.ripdpi.data.RelayMieruMtuMax
import com.poyka.ripdpi.data.RelayMieruMtuMin
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelaySecurityLayerReality
import com.poyka.ripdpi.data.RelaySecurityLayerTls
import com.poyka.ripdpi.data.RelaySshAuthTypePassword
import com.poyka.ripdpi.data.RelaySshAuthTypePrivateKey
import com.poyka.ripdpi.data.isSupportedChainEntryHop
import com.poyka.ripdpi.data.isSupportedChainExitHop
import com.poyka.ripdpi.data.isSupportedChainNonEntryHop
import com.poyka.ripdpi.data.isValidRelayMieruUsername
import com.poyka.ripdpi.data.normalizeRelayCloudflareTunnelMode
import com.poyka.ripdpi.data.normalizeRelayMasqueAuthMode
import com.poyka.ripdpi.data.relay.MaxNaiveConcurrency
import com.poyka.ripdpi.data.relay.NaiveExtraHeadersError
import com.poyka.ripdpi.data.relay.NaiveExtraHeadersResult
import com.poyka.ripdpi.data.relay.NativeVlessCapabilities
import com.poyka.ripdpi.data.relay.NativeVlessChoice
import com.poyka.ripdpi.data.relay.SnellUserKeyMaxBytes
import com.poyka.ripdpi.data.relay.isSupportedShadowsocksMethod
import com.poyka.ripdpi.data.relay.isValidNaiveCredentials
import com.poyka.ripdpi.data.relay.isValidRealityPublicKey
import com.poyka.ripdpi.data.relay.isValidRealityShortId
import com.poyka.ripdpi.data.relay.isValidShadowsocksCredentials
import com.poyka.ripdpi.data.relay.isValidTuicUuid
import com.poyka.ripdpi.data.relay.isValidVlessUuid
import com.poyka.ripdpi.data.relay.normalizeHysteria2PinSha256
import com.poyka.ripdpi.data.relay.normalizeRealityServerName
import com.poyka.ripdpi.data.relay.parseNaiveExtraHeaders
import com.poyka.ripdpi.data.relay.torBridgeValidationError
import com.poyka.ripdpi.data.relay.validateVlessRealityProfileFields
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.parseStrategyChainDsl
import com.poyka.ripdpi.data.strategy.validateStrategyChainUsage
import com.poyka.ripdpi.platform.supportedInDistribution
import com.poyka.ripdpi.ui.components.inputs.checkIp
import com.poyka.ripdpi.ui.components.inputs.validateIntRange
import com.poyka.ripdpi.ui.components.inputs.validatePort
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldBufferSize
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldDefaultTtl
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldMaxConnections
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldProxyIp
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldProxyPort
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptAuthKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptGoogleIp
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptIds
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAppsScriptVerifySsl
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayBridgeLine
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayChain
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayCloudflarePublishOrigin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayCloudflareTunnelToken
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayCredentials
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayLocalSocksPort
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueAuthMode
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueClientCertificate
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueClientKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueToken
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueUrl
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaiveConcurrency
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaiveExtraHeaders
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaivePassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaivePath
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaiveServerPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaiveUsername
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayPassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayProfileId
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayRealityPublicKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayRealityShortId
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayServer
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayServerName
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayServerPort
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayShadowTlsInnerProfile
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayShadowTlsPassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayShadowsocksMethod
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelaySnellUserKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelaySnowflakeBrokerUrl
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayTuicUuid
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayUdp
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessFlow
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessTransport
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessUuid
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayWebTunnelUrl
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayXhttpMode
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldStrategyChain
import com.poyka.ripdpi.ui.feature.connection.bufferSizeDiv
import com.poyka.ripdpi.ui.feature.connection.defaultTtlMax
import com.poyka.ripdpi.ui.feature.connection.relay.isSupportedMasqueTcpProtocol
import com.poyka.ripdpi.ui.feature.connection.relay.relayFinalmaskErrorField
import com.poyka.ripdpi.ui.feature.connection.relay.relayLines
import com.poyka.ripdpi.ui.feature.connection.relay.relayServerOptionErrors
import com.poyka.ripdpi.ui.feature.connection.relay.selectedVlessFlow
import com.poyka.ripdpi.ui.feature.connection.relay.supportsUdpRelay
import com.poyka.ripdpi.ui.feature.connection.relay.validateRelayFinalmaskDraft
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableMap

internal fun validateConfigDraft(
    draft: ConnectionDraft,
    supportsMasquePrivacyPass: Boolean = false,
    relayProfiles: List<RelayProfileRecord> = emptyList(),
    rawPacketOperationsEnabled: Boolean = false,
): ImmutableMap<String, String> =
    buildMap {
        putAll(validateBaseDraft(draft))
        val profileId = draft.relayProfileId.ifBlank { DefaultRelayProfileId }
        if (relayProfiles.any { profile ->
                profile.id == profileId &&
                    (draft.editingRelayProfileId != profileId || draft.editingRelayProfileAtOpen != profile)
            }
        ) {
            put(ConnectionFieldRelayProfileId, "taken")
        }
        if (draft.relayEnabled && !draft.useCommandLineSettings) {
            putAll(validateRelayDraft(draft, supportsMasquePrivacyPass, relayProfiles))
        }
        validateStrategyDraft(draft, rawPacketOperationsEnabled)?.let { put(ConnectionFieldStrategyChain, it) }
    }.toImmutableMap()

private fun validateBaseDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        if (!checkIp(draft.proxyIp)) {
            put(ConnectionFieldProxyIp, "invalid_proxy_ip")
        }
        if (!validatePort(draft.proxyPort)) {
            put(ConnectionFieldProxyPort, "invalid_port")
        }
        if (!validateIntRange(draft.maxConnections, 1, Short.MAX_VALUE.toInt())) {
            put(ConnectionFieldMaxConnections, "out_of_range")
        }
        if (!validateIntRange(draft.bufferSize, 1, Int.MAX_VALUE / bufferSizeDiv)) {
            put(ConnectionFieldBufferSize, "out_of_range")
        }
        if (draft.defaultTtl.isNotEmpty() && !validateIntRange(draft.defaultTtl, 0, defaultTtlMax)) {
            put(ConnectionFieldDefaultTtl, "out_of_range")
        }
    }

private fun validateRelayDraft(
    draft: ConnectionDraft,
    supportsMasquePrivacyPass: Boolean,
    relayProfiles: List<RelayProfileRecord>,
): Map<String, String> =
    buildMap {
        if (!validatePort(draft.relayLocalSocksPort)) {
            put(ConnectionFieldRelayLocalSocksPort, "invalid_port")
        }
        putAll(validateRelayKindDraft(draft, supportsMasquePrivacyPass, relayProfiles))
        putAll(relayServerOptionErrors(draft))
        validateRelayFinalmaskDraft(draft)?.let { put(relayFinalmaskErrorField(draft, it), it) }
        // Shadowsocks has no UDP toggle; saving clears UDP for a legacy method instead of blocking it.
        if (draft.relayUdpEnabled && draft.relayKind != RelayKindShadowsocks && !draft.supportsUdpRelay()) {
            putCredentialError(ConnectionFieldRelayUdp, "unsupported")
        }
    }

private fun validateRelayKindDraft(
    draft: ConnectionDraft,
    supportsMasquePrivacyPass: Boolean,
    relayProfiles: List<RelayProfileRecord>,
): Map<String, String> =
    when (draft.relayKind) {
        RelayKindVlessReality -> {
            validateVlessRealityDraft(draft)
        }

        RelayKindVless, RelayKindTrojan, RelayKindShadowsocks,
        RelayKindGoogleAppsScript, RelayKindMieru, RelayKindSnell, RelayKindSsh,
        -> {
            validateImportedKindDraft(draft)
        }

        RelayKindCloudflareTunnel -> {
            validateCloudflareTunnelDraft(draft)
        }

        RelayKindHysteria2 -> {
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayServerName to requiredError(draft.relayServerName),
                ConnectionFieldRelayPassword to requiredError(draft.relayHysteriaPassword),
            )
        }

        RelayKindTuicV5 -> {
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayServerName to requiredError(draft.relayServerName),
                ConnectionFieldRelayTuicUuid to
                    (
                        requiredError(
                            draft.relayTuicUuid,
                        ) ?: "invalid".takeUnless { isValidTuicUuid(draft.relayTuicUuid) }
                    ),
                ConnectionFieldRelayPassword to requiredError(draft.relayTuicPassword),
            )
        }

        RelayKindAnyTls -> {
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayPassword to requiredError(draft.relayAnyTlsPassword),
            )
        }

        RelayKindShadowTlsV3 -> {
            validateShadowTlsDraft(draft)
        }

        RelayKindNaiveProxy -> {
            validateNaiveProxyDraft(draft)
        }

        RelayKindSnowflake -> {
            validateTcpOnlyCredentialDraft(
                draft.relayUdpEnabled,
                ConnectionFieldRelaySnowflakeBrokerUrl to draft.relaySnowflakeBrokerUrl,
            )
        }

        RelayKindWebTunnel -> {
            validateTcpOnlyCredentialDraft(
                draft.relayUdpEnabled,
                ConnectionFieldRelayWebTunnelUrl to draft.relayWebTunnelUrl,
            )
        }

        RelayKindObfs4 -> {
            validateTcpOnlyCredentialDraft(
                draft.relayUdpEnabled,
                ConnectionFieldRelayBridgeLine to draft.relayPtBridgeLine,
            )
        }

        RelayKindTor -> {
            validateTorDraft(draft)
        }

        RelayKindChainRelay -> {
            validateChainRelayDraft(draft, relayProfiles)
        }

        RelayKindMasque -> {
            validateMasqueDraft(draft, supportsMasquePrivacyPass)
        }

        else -> {
            emptyMap()
        }
    }

private fun validateTorDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        putCredentialError(ConnectionFieldRelayBridgeLine, torBridgeValidationError(draft.relayPtBridgeLine))
    }

private fun validateImportedKindDraft(draft: ConnectionDraft): Map<String, String> =
    when (draft.relayKind) {
        RelayKindVless -> {
            validatePlainVlessDraft(draft)
        }

        RelayKindTrojan -> {
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayServerName to requiredError(draft.relayServerName),
                ConnectionFieldRelayPassword to requiredError(draft.relayTrojanPassword),
            )
        }

        RelayKindShadowsocks -> {
            validateShadowsocksDraft(draft)
        }

        RelayKindSnell -> {
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayPassword to requiredError(draft.relaySnellPsk),
                ConnectionFieldRelaySnellUserKey to
                    "invalid".takeIf {
                        draft.relaySnellUserKey.toByteArray(Charsets.UTF_8).size > SnellUserKeyMaxBytes
                    },
            )
        }

        RelayKindGoogleAppsScript -> {
            validateAppsScriptDraft(draft)
        }

        RelayKindMieru -> {
            validateMieruDraft(draft)
        }

        RelayKindSsh -> {
            validateSshDraft(draft)
        }

        else -> {
            emptyMap()
        }
    }

private fun validatePlainVlessDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        putAll(
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayServerName to requiredError(draft.relayServerName),
                ConnectionFieldRelayVlessUuid to vlessUuidError(draft.relayVlessUuid),
            ),
        )
        putAll(draft.nativeVlessErrors(RelaySecurityLayerTls))
    }

private fun validateShadowsocksDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        val method = draft.relayShadowsocksMethod
        val password = draft.relayShadowsocksPassword
        putAll(
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayShadowsocksMethod to
                    (requiredError(method) ?: "unsupported".takeUnless { isSupportedShadowsocksMethod(method) }),
                ConnectionFieldRelayPassword to
                    (
                        requiredError(password) ?: "invalid".takeIf {
                            isSupportedShadowsocksMethod(method) && !isValidShadowsocksCredentials(method, password)
                        }
                    ),
            ),
        )
    }

private fun validateAppsScriptDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        if (draft.mode != Mode.Proxy) {
            put(ConnectionFieldRelayCredentials, "unsupported")
        }
        putCredentialError(
            ConnectionFieldRelayAppsScriptVerifySsl,
            "unsupported".takeUnless { draft.relayAppsScriptVerifySsl },
        )
        putCredentialError(
            ConnectionFieldRelayAppsScriptIds,
            "required".takeIf { draft.relayAppsScriptScriptIds.relayLines().isEmpty() },
        )
        putCredentialError(ConnectionFieldRelayAppsScriptAuthKey, requiredError(draft.relayAppsScriptAuthKey))
        putCredentialError(
            ConnectionFieldRelayAppsScriptGoogleIp,
            "invalid".takeIf { draft.relayAppsScriptGoogleIp.isNotBlank() && !checkIp(draft.relayAppsScriptGoogleIp) },
        )
    }

private fun validateMieruDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        putAll(
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayCredentials to
                    "required".takeIf {
                        !isValidRelayMieruUsername(draft.relayMieruUsername) || draft.relayMieruPassword.isBlank()
                    },
            ),
        )
        // The native relay rejects the UDP carrier at connect time, so only TCP can activate.
        val protocolUnsupported = draft.relayMieruProtocol !in NativeMieruProtocols
        val multiplexingInvalid = draft.relayMieruMultiplexing !in NativeMieruMultiplexingLevels
        val mtuInvalid = draft.relayMieruMtu.toIntOrNull() !in RelayMieruMtuMin..RelayMieruMtuMax
        if (multiplexingInvalid || mtuInvalid) {
            put(ConnectionFieldRelayCredentials, "invalid")
        } else if (protocolUnsupported) {
            put(ConnectionFieldRelayCredentials, "unsupported")
        }
    }

private fun validateSshDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        putAll(
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayCredentials to requiredError(draft.relaySshUsername),
            ),
        )
        val authTypeInvalid = draft.relaySshAuthType !in setOf(RelaySshAuthTypePassword, RelaySshAuthTypePrivateKey)
        val credentialMissing =
            when (draft.relaySshAuthType) {
                RelaySshAuthTypePassword -> draft.relaySshPassword.isBlank()
                RelaySshAuthTypePrivateKey -> draft.relaySshPrivateKey.isBlank()
                else -> false
            }
        if (authTypeInvalid || credentialMissing) {
            put(ConnectionFieldRelayCredentials, "required")
        }
    }

private fun validateVlessRealityDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        // The per-field checks are the ones validateVlessRealityProfileFields runs before activation.
        putAll(
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayServerName to
                    (
                        requiredError(draft.relayServerName)
                            ?: "invalid".takeIf { normalizeRealityServerName(draft.relayServerName) == null }
                    ),
                ConnectionFieldRelayVlessUuid to vlessUuidError(draft.relayVlessUuid),
                ConnectionFieldRelayRealityPublicKey to
                    (
                        requiredError(draft.relayRealityPublicKey)
                            ?: "invalid".takeUnless { isValidRealityPublicKey(draft.relayRealityPublicKey) }
                    ),
                ConnectionFieldRelayRealityShortId to
                    "invalid".takeUnless { isValidRealityShortId(draft.relayRealityShortId) },
            ),
        )
        putAll(draft.nativeVlessErrors(RelaySecurityLayerReality))
    }

/** Puts the native VLESS rejection on the choice it names, naming the choice it conflicts with. */
private fun ConnectionDraft.nativeVlessErrors(security: String): Map<String, String> =
    when (
        NativeVlessCapabilities.rejectedChoice(
            security,
            relayVlessTransport,
            selectedVlessFlow(),
            relayXhttpMode,
            relayUdpEnabled,
        )
    ) {
        null -> emptyMap()
        NativeVlessChoice.Security -> mapOf(ConnectionFieldRelayCredentials to "unsupported")
        NativeVlessChoice.Transport -> mapOf(ConnectionFieldRelayVlessTransport to "unsupported")
        NativeVlessChoice.Flow -> mapOf(ConnectionFieldRelayVlessFlow to "conflict_vless_transport")
        NativeVlessChoice.XhttpMode -> mapOf(ConnectionFieldRelayXhttpMode to "unsupported")
        NativeVlessChoice.Udp -> mapOf(ConnectionFieldRelayVlessFlow to "conflict_udp")
    }

private fun requiredError(value: String): String? = "required".takeIf { value.isBlank() }

private fun MutableMap<String, String>.putCredentialError(
    field: String,
    error: String?,
) {
    if (error == null) return
    put(field, error)
    put(ConnectionFieldRelayCredentials, error)
}

private fun vlessUuidError(value: String): String? =
    requiredError(value) ?: "invalid".takeUnless { isValidVlessUuid(value) }

private fun validateCloudflareTunnelDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        if (draft.relayServer.isBlank()) put(ConnectionFieldRelayServer, "required")
        putCredentialError(ConnectionFieldRelayVlessUuid, requiredError(draft.relayVlessUuid))
        if (normalizeRelayCloudflareTunnelMode(draft.relayCloudflareTunnelMode) ==
            RelayCloudflareTunnelModePublishLocalOrigin
        ) {
            if (draft.relayCloudflarePublishLocalOriginUrl.isBlank()) {
                put(ConnectionFieldRelayCloudflarePublishOrigin, "required")
            }
            if (
                draft.relayCloudflareTunnelToken.isBlank() &&
                draft.relayCloudflareTunnelCredentialsJson.isBlank()
            ) {
                putCredentialError(ConnectionFieldRelayCloudflareTunnelToken, "required")
            }
        }
        if (draft.relayUdpEnabled) {
            put(ConnectionFieldRelayCredentials, "unsupported")
        }
    }

/** Server and port checks plus each field's error, keyed by field; a `null` error means the field is valid. */
private fun validateEndpointRelayDraft(
    draft: ConnectionDraft,
    vararg fieldErrors: Pair<String, String?>,
): Map<String, String> =
    buildMap {
        if (draft.relayServer.isBlank()) put(ConnectionFieldRelayServer, "required")
        if (!validatePort(draft.relayServerPort)) put(ConnectionFieldRelayServerPort, "invalid_port")
        fieldErrors.forEach { (field, error) -> error?.let { put(field, it) } }
    }

private fun validateShadowTlsDraft(draft: ConnectionDraft): Map<String, String> =
    validateTcpOnlyCredentialDraft(
        draft.relayUdpEnabled,
        ConnectionFieldRelayShadowTlsInnerProfile to draft.relayShadowTlsInnerProfileId,
        ConnectionFieldRelayShadowTlsPassword to draft.relayShadowTlsPassword,
    )

private fun validateNaiveProxyDraft(draft: ConnectionDraft): Map<String, String> =
    buildMap {
        putAll(
            validateEndpointRelayDraft(
                draft,
                ConnectionFieldRelayServerName to requiredError(draft.relayServerName),
            ),
        )
        putCredentialError(
            ConnectionFieldRelayNaiveUsername,
            requiredError(draft.relayNaiveUsername)
                ?: "invalid".takeUnless { isValidNaiveCredentials(draft.relayNaiveUsername, password = "") },
        )
        putCredentialError(
            ConnectionFieldRelayNaivePassword,
            "invalid".takeUnless { isValidNaiveCredentials(username = "user", draft.relayNaivePassword) },
        )
        (parseNaiveExtraHeaders(draft.relayNaiveExtraHeaders) as? NaiveExtraHeadersResult.Invalid)?.let {
            put(
                ConnectionFieldRelayNaiveExtraHeaders,
                if (it.error == NaiveExtraHeadersError.ReservedName) "reserved_header" else "invalid_headers",
            )
        }
        if (draft.relayNaiveServerPinSha256.isNotBlank() &&
            normalizeHysteria2PinSha256(draft.relayNaiveServerPinSha256) == null
        ) {
            put(ConnectionFieldRelayNaiveServerPin, "invalid_pin")
        }
        if (draft.relayNaivePath.isNotBlank() && !draft.relayNaivePath.startsWith("/")) {
            put(ConnectionFieldRelayNaivePath, "absolute_path")
        }
        val concurrency = draft.relayNaiveConcurrency.trim().toIntOrNull()
        if (concurrency == null || concurrency !in 1..MaxNaiveConcurrency) {
            put(ConnectionFieldRelayNaiveConcurrency, "out_of_range")
        }
        // HTTP/3 and concurrency run only in the upstream client, which has no pin.
        val upstreamOnly = draft.relayNaiveQuic || (concurrency != null && concurrency != 1)
        if (draft.relayNaiveServerPinSha256.isNotBlank() && upstreamOnly) {
            put(ConnectionFieldRelayNaiveServerPin, "unsupported")
        }
        if (draft.relayUdpEnabled) {
            put(ConnectionFieldRelayCredentials, "unsupported")
        }
    }

private fun validateTcpOnlyCredentialDraft(
    udpEnabled: Boolean,
    vararg requiredFields: Pair<String, String>,
): Map<String, String> =
    buildMap {
        requiredFields.forEach { (field, value) -> putCredentialError(field, requiredError(value)) }
        if (udpEnabled) {
            put(ConnectionFieldRelayCredentials, "unsupported")
        }
    }

private fun validateChainRelayDraft(
    draft: ConnectionDraft,
    relayProfiles: List<RelayProfileRecord>,
): Map<String, String> =
    buildMap {
        val hasEntryReference =
            draft.relayChainEntryProfileId.isNotBlank() || draft.relayChainEntryServer.isNotBlank()
        val hasExitReference =
            draft.relayChainExitProfileId.isNotBlank() || draft.relayChainExitServer.isNotBlank()
        putCredentialError(ConnectionFieldRelayChain, "invalid".takeIf { draft.hasInvalidInlineHop() })
        if (!hasEntryReference || !hasExitReference) {
            put(ConnectionFieldRelayServer, "required")
            put(ConnectionFieldRelayChain, "required")
        }
        validateChainRelayProfileSelection(draft, relayProfiles)?.let {
            put(ConnectionFieldRelayChain, it)
        }
    }

private fun ConnectionDraft.hasInvalidInlineHop(): Boolean =
    try {
        if (relayChainEntryProfileId.isBlank()) {
            validateVlessRealityProfileFields(
                relayChainEntryServer,
                relayChainEntryPort.toInt(),
                relayChainEntryUuid,
                relayChainEntryServerName,
                relayChainEntryPublicKey,
                relayChainEntryShortId,
            )
        }
        if (relayChainExitProfileId.isBlank()) {
            validateVlessRealityProfileFields(
                relayChainExitServer,
                relayChainExitPort.toInt(),
                relayChainExitUuid,
                relayChainExitServerName,
                relayChainExitPublicKey,
                relayChainExitShortId,
            )
        }
        false
    } catch (_: IllegalArgumentException) {
        true
    }

private fun validateMasqueDraft(
    draft: ConnectionDraft,
    supportsMasquePrivacyPass: Boolean,
): Map<String, String> =
    buildMap {
        putCredentialError(ConnectionFieldRelayMasqueUrl, requiredError(draft.relayMasqueUrl))
        when (normalizeRelayMasqueAuthMode(draft.relayMasqueAuthMode)) {
            RelayMasqueAuthModeNone -> {
                Unit
            }

            RelayMasqueAuthModeBearer, RelayMasqueAuthModePreshared -> {
                putCredentialError(ConnectionFieldRelayMasqueToken, requiredError(draft.relayMasqueAuthToken))
            }

            RelayMasqueAuthModePrivacyPass -> {
                putCredentialError(
                    ConnectionFieldRelayMasqueAuthMode,
                    "unsupported".takeUnless { supportsMasquePrivacyPass },
                )
            }

            RelayMasqueAuthModeCloudflareMtls -> {
                putCredentialError(
                    ConnectionFieldRelayMasqueClientCertificate,
                    requiredError(draft.relayMasqueClientCertificateChainPem),
                )
                putCredentialError(
                    ConnectionFieldRelayMasqueClientKey,
                    requiredError(draft.relayMasqueClientPrivateKeyPem),
                )
            }

            else -> {
                putCredentialError(ConnectionFieldRelayMasqueAuthMode, "required")
            }
        }
    }

private fun validateStrategyDraft(
    draft: ConnectionDraft,
    rawPacketOperationsEnabled: Boolean,
): String? =
    if (draft.useCommandLineSettings) {
        null
    } else {
        val chainValidation =
            parseStrategyChainDsl(draft.chainDsl).mapCatching { chain ->
                require(chain.supportedInDistribution())
                validateStrategyChainUsage(
                    tcpSteps = chain.tcpSteps,
                    udpSteps = chain.udpSteps,
                    mode = draft.mode,
                    useCommandLineSettings = draft.useCommandLineSettings,
                    externalPacketOperationsEnabled = rawPacketOperationsEnabled,
                )
            }
        if (chainValidation.isFailure) "invalid_chain" else null
    }

private fun validateChainRelayProfileSelection(
    draft: ConnectionDraft,
    relayProfiles: List<RelayProfileRecord>,
): String? =
    when {
        draft.relayChainMiddleProfileIds.any(String::isBlank) -> {
            "required"
        }

        draft.relayChainEntryProfileId.isNotBlank() &&
            draft.relayChainEntryProfileId == draft.relayChainExitProfileId -> {
            "same_hop"
        }

        else -> {
            validateResolvedChainProfiles(
                entryId = draft.relayChainEntryProfileId,
                exitId = draft.relayChainExitProfileId,
                middleIds = draft.relayChainMiddleProfileIds,
                relayProfiles = relayProfiles,
            )
        }
    }

private fun hasUnsupportedMasqueTcp(hops: List<RelayProfileRecord>): Boolean =
    hops.any { it.kind == RelayKindMasque && !isSupportedMasqueTcpProtocol(it.masqueTcpProtocol) }

private fun validateResolvedChainProfiles(
    entryId: String,
    exitId: String,
    middleIds: List<String>,
    relayProfiles: List<RelayProfileRecord>,
): String? {
    val byId = relayProfiles.associateBy { it.id }
    val entry = byId[entryId]
    val exit = byId[exitId]
    val middle = middleIds.map { byId[it] ?: return "required" }
    return when {
        (entryId.isNotBlank() && entry == null) || (exitId.isNotBlank() && exit == null) -> "required"
        entry != null && !entry.isSupportedChainEntryHop() && !entry.isSupportedChainExitHop() -> "unsupported"
        exit != null && !exit.isSupportedChainEntryHop() && !exit.isSupportedChainExitHop() -> "unsupported"
        entry != null && !entry.isSupportedChainEntryHop() -> "unsupported_entry"
        exit != null && !exit.isSupportedChainExitHop() -> "unsupported_exit"
        middle.any { !it.isSupportedChainNonEntryHop() } -> "unsupported"
        hasUnsupportedMasqueTcp(middle + listOfNotNull(entry, exit)) -> "unsupported"
        else -> null
    }
}
