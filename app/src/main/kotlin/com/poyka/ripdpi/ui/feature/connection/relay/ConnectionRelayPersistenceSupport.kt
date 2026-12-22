package com.poyka.ripdpi.ui.feature.connection.relay

import com.poyka.ripdpi.data.DefaultRelayLocalSocksPort
import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.DefaultSnowflakeBrokerUrl
import com.poyka.ripdpi.data.DefaultSnowflakeFrontDomain
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindMieru
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindSsh
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayMieruMtuDefault
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelaySecurityLayerTls
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.normalizeRelayCloudflareTunnelMode
import com.poyka.ripdpi.data.normalizeRelayFinalmaskType
import com.poyka.ripdpi.data.normalizeRelayMasqueAuthMode
import com.poyka.ripdpi.data.normalizeTuicCongestionControl
import com.poyka.ripdpi.data.relay.NaiveExtraHeadersResult
import com.poyka.ripdpi.data.relay.normalizeHysteria2PinSha256
import com.poyka.ripdpi.data.relay.parseNaiveExtraHeaders
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.LegacyChainEntryProfileSuffix
import com.poyka.ripdpi.ui.feature.connection.LegacyChainExitProfileSuffix
import com.poyka.ripdpi.ui.feature.connection.defaultRelayPort

internal fun ConnectionDraft.withRelayArtifacts(
    profile: RelayProfileRecord?,
    credentials: RelayCredentialRecord?,
): ConnectionDraft =
    copy(
        sourceRelayProfile = profile,
        sourceRelayCredentials = credentials,
        relayVlessFlow = null,
        editingRelayProfileId = profile?.id.orEmpty(),
        editingRelayProfileAtOpen = profile,
        editingRelayCredentialsAtOpen = credentials,
        relayPresetId = profile?.presetId.orEmpty(),
        relayVlessUuid = credentials?.vlessUuid.orEmpty(),
        relayAnyTlsPassword = credentials?.anyTlsPassword.orEmpty(),
        relayHysteriaPassword = credentials?.hysteriaPassword.orEmpty(),
        relayHysteriaSalamanderKey = credentials?.hysteriaSalamanderKey.orEmpty(),
        relayTuicUuid = credentials?.tuicUuid.orEmpty(),
        relayTuicPassword = credentials?.tuicPassword.orEmpty(),
        relayShadowTlsPassword = credentials?.shadowTlsPassword.orEmpty(),
        relayTrojanPassword = credentials?.trojanPassword.orEmpty(),
        relayShadowsocksMethod = credentials?.shadowsocksMethod.orEmpty(),
        relayShadowsocksPassword = credentials?.shadowsocksPassword.orEmpty(),
        relayAppsScriptAuthKey = credentials?.appsScriptAuthKey.orEmpty(),
        relayMieruUsername = credentials?.mieruUsername.orEmpty(),
        relayMieruPassword = credentials?.mieruPassword.orEmpty(),
        relaySshUsername = credentials?.sshUsername.orEmpty(),
        relaySshPassword = credentials?.sshPassword.orEmpty(),
        relaySshPrivateKey = credentials?.sshPrivateKey.orEmpty(),
        relaySshPrivateKeyPassphrase = credentials?.sshPrivateKeyPassphrase.orEmpty(),
        relayAppsScriptScriptIds = profile?.appsScriptScriptIds?.joinToString("\n").orEmpty(),
        relayAppsScriptGoogleIp = profile?.appsScriptGoogleIp.orEmpty(),
        relayAppsScriptFrontDomain = profile?.appsScriptFrontDomain.orEmpty(),
        relayAppsScriptSniHosts = profile?.appsScriptSniHosts?.joinToString("\n").orEmpty(),
        relayAppsScriptVerifySsl = profile?.appsScriptVerifySsl ?: relayAppsScriptVerifySsl,
        relayAppsScriptParallelRelay = profile?.appsScriptParallelRelay ?: relayAppsScriptParallelRelay,
        relayAppsScriptDirectHosts = profile?.appsScriptDirectHosts?.joinToString("\n").orEmpty(),
        relayMieruProtocol = profile?.mieruProtocol ?: relayMieruProtocol,
        relayMieruMultiplexing = profile?.mieruMultiplexing ?: relayMieruMultiplexing,
        relayMieruMtu = profile?.mieruMtu?.toString() ?: relayMieruMtu,
        relaySshAuthType = profile?.sshAuthType ?: relaySshAuthType,
        relaySshHostKeyFingerprint = profile?.sshHostKeyFingerprint.orEmpty(),
        relaySshStrictHostKey = profile?.sshStrictHostKey ?: relaySshStrictHostKey,
        relayNaiveUsername = credentials?.naiveUsername.orEmpty(),
        relayNaivePassword = credentials?.naivePassword.orEmpty(),
        relayNaiveExtraHeaders = credentials?.naiveExtraHeaders.orEmpty(),
        relayNaiveServerPinSha256 = credentials?.naiveServerPinSha256.orEmpty(),
        relayNaiveQuic = credentials?.naiveQuic ?: false,
        relayNaiveConcurrency = (credentials?.naiveConcurrency ?: 1).toString(),
        relayCloudflareCredentialsRef =
            profile
                ?.cloudflareCredentialsRef
                ?.ifBlank { relayCloudflareCredentialsRef }
                ?: relayCloudflareCredentialsRef,
        relayCloudflareTunnelToken = credentials?.cloudflareTunnelToken.orEmpty(),
        relayCloudflareTunnelCredentialsJson = credentials?.cloudflareTunnelCredentialsJson.orEmpty(),
        relayPtBridgeLine = profile?.ptBridgeLine.orEmpty(),
        relayWebTunnelUrl = profile?.ptWebTunnelUrl.orEmpty(),
        relaySnowflakeBrokerUrl =
            profile
                ?.ptSnowflakeBrokerUrl
                ?.ifBlank { DefaultSnowflakeBrokerUrl }
                ?: DefaultSnowflakeBrokerUrl,
        relaySnowflakeFrontDomain =
            profile
                ?.ptSnowflakeFrontDomain
                ?.ifBlank { DefaultSnowflakeFrontDomain }
                ?: DefaultSnowflakeFrontDomain,
        relayChainEntryUuid = credentials?.chainEntryUuid.orEmpty(),
        relayChainExitUuid = credentials?.chainExitUuid.orEmpty(),
        relayMasqueAuthMode =
            normalizeRelayMasqueAuthMode(credentials?.masqueAuthMode)
                ?: relayMasqueAuthMode,
        relayMasqueAuthToken = credentials?.masqueAuthToken.orEmpty(),
        relayMasqueClientCertificateChainPem = credentials?.masqueClientCertificateChainPem.orEmpty(),
        relayMasqueClientPrivateKeyPem = credentials?.masqueClientPrivateKeyPem.orEmpty(),
    ).withServerOptions(profile, credentials)

internal fun ConnectionDraft.withSavedRelayIdentity(
    profile: RelayProfileRecord,
    credentials: RelayCredentialRecord,
): ConnectionDraft =
    copy(
        relayProfileId = profile.id,
        sourceRelayProfile = profile,
        sourceRelayCredentials = credentials,
        relayVlessFlow = null,
        editingRelayProfileId = profile.id,
        editingRelayProfileAtOpen = profile,
        editingRelayCredentialsAtOpen = credentials,
    )

internal fun ConnectionDraft.withSavedRelayIdentityFrom(savedDraft: ConnectionDraft): ConnectionDraft =
    if (
        relayProfileId.ifBlank { DefaultRelayProfileId } == savedDraft.relayProfileId &&
        relayKind == savedDraft.relayKind
    ) {
        copy(
            relayProfileId = savedDraft.relayProfileId,
            sourceRelayProfile = savedDraft.sourceRelayProfile,
            sourceRelayCredentials = savedDraft.sourceRelayCredentials,
            editingRelayProfileId = savedDraft.editingRelayProfileId,
            editingRelayProfileAtOpen = savedDraft.editingRelayProfileAtOpen,
            editingRelayCredentialsAtOpen = savedDraft.editingRelayCredentialsAtOpen,
        )
    } else {
        this
    }

internal fun ConnectionDraft.toRelayProfileRecord(profileId: String): RelayProfileRecord {
    val source = matchingSourceRelayProfile(profileId)
    return (source ?: RelayProfileRecord())
        .copy(
            id = profileId,
            kind = relayKind,
            presetId = relayPresetId,
            server = relayServer,
            serverPort = relayServerPort.toIntOrNull() ?: defaultRelayPort,
            serverName = if (relayKind == RelayKindAnyTls) relayServerName.ifBlank { relayServer } else relayServerName,
            securityLayer =
                source?.securityLayer
                    ?: if (relayKind == RelayKindVless) RelaySecurityLayerTls else RelayProfileRecord().securityLayer,
            vlessFlow = selectedVlessFlow(),
            realityPublicKey = relayRealityPublicKey.trim(),
            realityShortId = relayRealityShortId.trim(),
            vlessTransport = relayVlessTransport,
            xhttpPath = relayXhttpPath,
            xhttpHost = relayXhttpHost,
            xhttpMode = relayXhttpMode,
            xhttpMaxConnections = xhttpMaxConnectionsOrNull(),
            cloudflareTunnelMode = normalizeRelayCloudflareTunnelMode(relayCloudflareTunnelMode),
            cloudflarePublishLocalOriginUrl = relayCloudflarePublishLocalOriginUrl,
            cloudflareCredentialsRef =
                relayCloudflareCredentialsRef.ifBlank { relayProfileId }.ifBlank { DefaultRelayProfileId },
            chainEntryServer = "",
            chainEntryPort = defaultRelayPort,
            chainEntryServerName = "",
            chainEntryPublicKey = "",
            chainEntryShortId = "",
            chainEntryProfileId = if (relayKind == RelayKindChainRelay) relayChainEntryProfileId else "",
            chainExitServer = "",
            chainExitPort = defaultRelayPort,
            chainExitServerName = "",
            chainExitPublicKey = "",
            chainExitShortId = "",
            chainExitProfileId = if (relayKind == RelayKindChainRelay) relayChainExitProfileId else "",
            chainMiddleProfileIds = if (relayKind == RelayKindChainRelay) relayChainMiddleProfileIds else emptyList(),
            masqueUrl = relayMasqueUrl,
            masqueUseHttp2Fallback = relayMasqueUseHttp2Fallback,
            masqueCloudflareGeohashEnabled = relayMasqueCloudflareGeohashEnabled,
            // Native TUIC rejects 0-RTT, so a saved profile never enables it.
            tuicZeroRtt = false,
            tuicCongestionControl = normalizeTuicCongestionControl(relayTuicCongestionControl),
            tuicRootCertificatePem = relayTuicRootCertificatePem.trim(),
            trojanRootCertificatePem = relayTrojanRootCertificatePem.trim(),
            masqueRootCertificatePem = relayMasqueRootCertificatePem.trim(),
            tuicAlpn = relayTuicAlpn.trim(),
            shadowTlsInnerProfileId = relayShadowTlsInnerProfileId,
            naivePath = relayNaivePath,
            appsScriptScriptIds = relayAppsScriptScriptIds.preserveRelayLines(source?.appsScriptScriptIds),
            appsScriptGoogleIp = relayAppsScriptGoogleIp,
            appsScriptFrontDomain = relayAppsScriptFrontDomain,
            appsScriptSniHosts = relayAppsScriptSniHosts.preserveRelayLines(source?.appsScriptSniHosts),
            appsScriptVerifySsl = relayAppsScriptVerifySsl,
            appsScriptParallelRelay = relayAppsScriptParallelRelay,
            appsScriptDirectHosts = relayAppsScriptDirectHosts.preserveRelayLines(source?.appsScriptDirectHosts),
            mieruProtocol = relayMieruProtocol,
            mieruMultiplexing = relayMieruMultiplexing,
            mieruMtu = relayMieruMtu.toIntOrNull() ?: RelayMieruMtuDefault,
            sshAuthType = relaySshAuthType,
            sshHostKeyFingerprint = relaySshHostKeyFingerprint,
            sshStrictHostKey = relaySshStrictHostKey,
            ptBridgeLine = relayPtBridgeLine,
            ptWebTunnelUrl = relayWebTunnelUrl,
            ptSnowflakeBrokerUrl = relaySnowflakeBrokerUrl.ifBlank { DefaultSnowflakeBrokerUrl },
            ptSnowflakeFrontDomain = relaySnowflakeFrontDomain.ifBlank { DefaultSnowflakeFrontDomain },
            udpEnabled = relayUdpEnabled && (relayKind == RelayKindVless || supportsUdpRelay()),
            tcpFallbackEnabled = relayMasqueUseHttp2Fallback,
            localSocksPort = relayLocalSocksPort.toIntOrNull() ?: DefaultRelayLocalSocksPort,
            finalmaskType = normalizeRelayFinalmaskType(relayFinalmaskType),
            finalmaskHeaderHex = relayFinalmaskHeaderHex,
            finalmaskTrailerHex = relayFinalmaskTrailerHex,
            finalmaskRandRange = relayFinalmaskRandRange,
            finalmaskSudokuSeed = relayFinalmaskSudokuSeed,
            finalmaskFragmentPackets = relayFinalmaskFragmentPackets.toIntOrNull() ?: 0,
            finalmaskFragmentMinBytes = relayFinalmaskFragmentMinBytes.toIntOrNull() ?: 0,
            finalmaskFragmentMaxBytes = relayFinalmaskFragmentMaxBytes.toIntOrNull() ?: 0,
        ).withServerOptions(this)
}

internal fun ConnectionDraft.toRelayCredentialRecord(profileId: String): RelayCredentialRecord {
    val source = sourceRelayCredentials
    return (matchingSourceRelayCredentials(profileId) ?: RelayCredentialRecord(profileId))
        .copy(
            profileId = profileId,
            vlessUuid = relayVlessUuid.ifBlank { null },
            chainEntryUuid = null,
            chainExitUuid = null,
            anyTlsPassword = relayAnyTlsPassword.ifBlank { null },
            hysteriaPassword = relayHysteriaPassword.ifBlank { null },
            hysteriaSalamanderKey = relayHysteriaSalamanderKey.ifBlank { null },
            tuicUuid = relayTuicUuid.ifBlank { null },
            tuicPassword = relayTuicPassword.ifBlank { null },
            shadowTlsPassword = relayShadowTlsPassword.ifBlank { null },
            trojanPassword = kindCredential(profileId, RelayKindTrojan, relayTrojanPassword, source?.trojanPassword),
            shadowsocksMethod =
                kindCredential(
                    profileId,
                    RelayKindShadowsocks,
                    relayShadowsocksMethod,
                    source?.shadowsocksMethod,
                ),
            shadowsocksPassword =
                kindCredential(
                    profileId,
                    RelayKindShadowsocks,
                    relayShadowsocksPassword,
                    source?.shadowsocksPassword,
                ),
            appsScriptAuthKey =
                kindCredential(
                    profileId,
                    RelayKindGoogleAppsScript,
                    relayAppsScriptAuthKey,
                    source?.appsScriptAuthKey,
                ),
            mieruUsername =
                kindCredential(
                    profileId,
                    RelayKindMieru,
                    relayMieruUsername,
                    source?.mieruUsername,
                ),
            mieruPassword = kindCredential(profileId, RelayKindMieru, relayMieruPassword, source?.mieruPassword),
            sshUsername = kindCredential(profileId, RelayKindSsh, relaySshUsername, source?.sshUsername),
            sshPassword = kindCredential(profileId, RelayKindSsh, relaySshPassword, source?.sshPassword),
            sshPrivateKey = kindCredential(profileId, RelayKindSsh, relaySshPrivateKey, source?.sshPrivateKey),
            sshPrivateKeyPassphrase =
                kindCredential(
                    profileId,
                    RelayKindSsh,
                    relaySshPrivateKeyPassphrase,
                    source?.sshPrivateKeyPassphrase,
                ),
            naiveUsername = relayNaiveUsername.ifBlank { null },
            // A username with an empty password is an authenticated identity, not "no auth".
            naivePassword = if (relayNaiveUsername.isBlank()) null else relayNaivePassword,
            naiveExtraHeaders = naiveExtraHeadersOrNull(relayNaiveExtraHeaders),
            naiveServerPinSha256 = normalizeHysteria2PinSha256(relayNaiveServerPinSha256),
            naiveQuic = relayNaiveQuic,
            // Validation keeps the editor from saving a value outside 1..MaxNaiveConcurrency.
            naiveConcurrency = relayNaiveConcurrency.trim().toIntOrNull() ?: 1,
            masqueAuthMode = normalizeRelayMasqueAuthMode(relayMasqueAuthMode),
            masqueAuthToken = relayMasqueAuthToken.ifBlank { null },
            masqueClientCertificateChainPem = relayMasqueClientCertificateChainPem.ifBlank { null },
            masqueClientPrivateKeyPem = relayMasqueClientPrivateKeyPem.ifBlank { null },
            cloudflareTunnelToken = relayCloudflareTunnelToken.ifBlank { null },
            cloudflareTunnelCredentialsJson = relayCloudflareTunnelCredentialsJson.ifBlank { null },
        ).withServerOptions(this)
}

private fun naiveExtraHeadersOrNull(raw: String): String? =
    (parseNaiveExtraHeaders(raw) as? NaiveExtraHeadersResult.Valid)?.normalized?.ifEmpty { null }

private fun ConnectionDraft.kindCredential(
    profileId: String,
    kind: String,
    value: String,
    previous: String?,
): String? =
    when {
        sourceRelayProfile != null && matchingSourceRelayProfile(profileId) == null -> null
        relayKind == kind -> value.ifBlank { null }
        else -> previous
    }

private fun String.preserveRelayLines(previous: List<String>?): List<String> =
    if (previous != null && this == previous.joinToString("\n")) previous else relayLines()

private fun ConnectionDraft.matchingSourceRelayProfile(profileId: String): RelayProfileRecord? =
    sourceRelayProfile?.takeIf { it.id == profileId && it.kind == relayKind }

private fun ConnectionDraft.matchingSourceRelayCredentials(profileId: String): RelayCredentialRecord? =
    sourceRelayCredentials?.takeIf {
        it.profileId == profileId && matchingSourceRelayProfile(profileId) != null
    }

internal fun ConnectionDraft.applyRelayDraftEdit(transform: ConnectionDraft.() -> ConnectionDraft): ConnectionDraft =
    transform().discardReboundRelaySource(this)

private fun ConnectionDraft.discardReboundRelaySource(previous: ConnectionDraft): ConnectionDraft =
    if (relayProfileId != previous.relayProfileId || relayKind != previous.relayKind) {
        if (previous.sourceRelayProfile == null) {
            copy(sourceRelayProfile = null, sourceRelayCredentials = null)
        } else {
            copy(
                sourceRelayProfile = null,
                sourceRelayCredentials = null,
                relayVlessUuid = "",
                relayAnyTlsPassword = "",
                relayHysteriaPassword = "",
                relayHysteriaSalamanderKey = "",
                relayTuicUuid = "",
                relayTuicPassword = "",
                relayShadowTlsPassword = "",
                relayTrojanPassword = "",
                relayShadowsocksMethod = "",
                relayShadowsocksPassword = "",
                relayAppsScriptAuthKey = "",
                relayMieruUsername = "",
                relayMieruPassword = "",
                relaySshUsername = "",
                relaySshPassword = "",
                relaySshPrivateKey = "",
                relaySshPrivateKeyPassphrase = "",
                relaySshHostKeyFingerprint = "",
                relayNaiveUsername = "",
                relayNaivePassword = "",
                relayNaiveExtraHeaders = "",
                relayNaiveServerPinSha256 = "",
                relayMasqueAuthToken = "",
                relayMasqueClientCertificateChainPem = "",
                relayMasqueClientPrivateKeyPem = "",
                relayCloudflareTunnelToken = "",
                relayCloudflareTunnelCredentialsJson = "",
            ).withServerOptions(profile = null, credentials = null)
        }
    } else {
        this
    }

internal suspend fun migrateLegacyChainRelayDraft(
    draft: ConnectionDraft,
    profileMutations: ProfileMutationCoordinator,
    newProfileId: suspend (String) -> String,
): ConnectionDraft {
    if (draft.relayKind != RelayKindChainRelay) {
        return draft
    }
    val chainProfileId = draft.relayProfileId.ifBlank { DefaultRelayProfileId }
    val entryProfileId =
        draft.relayChainEntryProfileId.ifBlank {
            migrateLegacyChainHopProfile(
                profileId = newProfileId(chainProfileId + LegacyChainEntryProfileSuffix),
                server = draft.relayChainEntryServer,
                serverPort = draft.relayChainEntryPort,
                serverName = draft.relayChainEntryServerName,
                realityPublicKey = draft.relayChainEntryPublicKey,
                realityShortId = draft.relayChainEntryShortId,
                vlessUuid = draft.relayChainEntryUuid,
                profileMutations = profileMutations,
            )
        }
    val exitProfileId =
        draft.relayChainExitProfileId.ifBlank {
            migrateLegacyChainHopProfile(
                profileId = newProfileId(chainProfileId + LegacyChainExitProfileSuffix),
                server = draft.relayChainExitServer,
                serverPort = draft.relayChainExitPort,
                serverName = draft.relayChainExitServerName,
                realityPublicKey = draft.relayChainExitPublicKey,
                realityShortId = draft.relayChainExitShortId,
                vlessUuid = draft.relayChainExitUuid,
                profileMutations = profileMutations,
            )
        }
    return draft.copy(
        relayChainEntryServer = "",
        relayChainEntryPort = defaultRelayPort.toString(),
        relayChainEntryServerName = "",
        relayChainEntryPublicKey = "",
        relayChainEntryShortId = "",
        relayChainEntryUuid = "",
        relayChainEntryProfileId = entryProfileId,
        relayChainExitServer = "",
        relayChainExitPort = defaultRelayPort.toString(),
        relayChainExitServerName = "",
        relayChainExitPublicKey = "",
        relayChainExitShortId = "",
        relayChainExitUuid = "",
        relayChainExitProfileId = exitProfileId,
    )
}

internal suspend fun migrateLegacyChainHopProfile(
    profileId: String,
    server: String,
    serverPort: String,
    serverName: String,
    realityPublicKey: String,
    realityShortId: String,
    vlessUuid: String,
    profileMutations: ProfileMutationCoordinator,
): String {
    if (server.isBlank()) {
        return ""
    }
    val profile =
        RelayProfileRecord(
            id = profileId,
            kind = RelayKindVlessReality,
            server = server,
            serverPort = serverPort.toIntOrNull() ?: defaultRelayPort,
            serverName = serverName,
            realityPublicKey = realityPublicKey.trim(),
            realityShortId = realityShortId.trim(),
            vlessTransport = RelayVlessTransportRealityTcp,
            udpEnabled = false,
        )
    val credentials =
        RelayCredentialRecord(
            profileId = profileId,
            vlessUuid = vlessUuid.ifBlank { null },
        )
    val outcome =
        profileMutations.upsertRelay(
            profileMutations.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.SavedEdit),
            profile,
            credentials,
            enabled = false,
            select = false,
            expectedState = ExpectedRelayProfileState(null, null),
        )
    check(outcome != ProfileMutationOutcome.Superseded) { "Chain migration was superseded" }
    return profileId
}

internal fun ConnectionDraft.selectedVlessFlow(): String =
    relayVlessFlow ?: matchingSourceRelayProfile(relayProfileId.ifBlank { DefaultRelayProfileId })?.vlessFlow
        ?: com.poyka.ripdpi.data.relay.NativeVlessCapabilities.defaultFlow(
            if (relayKind == RelayKindVless) RelaySecurityLayerTls else com.poyka.ripdpi.data.RelaySecurityLayerReality,
            relayVlessTransport,
        )
