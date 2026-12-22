package com.poyka.ripdpi.ui.feature.connection.relay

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
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.isSupportedChainEntryHop
import com.poyka.ripdpi.data.isSupportedChainExitHop
import com.poyka.ripdpi.data.relay.RelayTrustDomain
import com.poyka.ripdpi.data.relay.RelayTrustDomainWarning
import com.poyka.ripdpi.data.relay.detectRelayChainTrustWarning
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.RelayChainMaxHopsUi
import com.poyka.ripdpi.ui.feature.connection.RelayChainMinHopsUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

data class RelayProfileUiState(
    val id: String,
    val kind: String,
    val kindLabel: String,
    val jurisdiction: String,
    val operatorName: String,
    val name: String = id,
) {
    val selectorLabel: String
        get() = "$name · $kindLabel"

    val trustLabel: String
        get() =
            listOf(operatorName, jurisdiction)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "Trust domain not set" }
}

internal fun buildRelayProfileOptions(
    records: List<RelayProfileRecord>,
    chainProfileId: String,
    serverNames: Map<String, String> = emptyMap(),
): ImmutableList<RelayProfileUiState> =
    records
        .asSequence()
        .filter { it.id != chainProfileId }
        .filter { it.isSupportedChainEntryHop() || it.isSupportedChainExitHop() }
        .toRelayProfileUiStates(serverNames)

internal fun buildVpnProfileOptions(
    records: List<RelayProfileRecord>,
    serverNames: Map<String, String> = emptyMap(),
): ImmutableList<RelayProfileUiState> =
    records
        .asSequence()
        .toRelayProfileUiStates(serverNames)

private fun Sequence<RelayProfileRecord>.toRelayProfileUiStates(
    serverNames: Map<String, String>,
): ImmutableList<RelayProfileUiState> =
    this
        .sortedBy { it.id }
        .map { record ->
            RelayProfileUiState(
                id = record.id,
                kind = record.kind,
                kindLabel = record.kind.relayKindLabel(),
                jurisdiction = record.jurisdiction,
                operatorName = record.operatorName,
                name = serverNames[record.id] ?: record.id,
            )
        }.toList()
        .toImmutableList()

internal fun resolveRelayChainTrustWarning(
    draft: ConnectionDraft,
    profiles: List<RelayProfileUiState>,
): RelayTrustDomainWarning? =
    draft
        .takeIf { it.relayKind == RelayKindChainRelay }
        ?.let { chainDraft ->
            val hops =
                chainDraft.relayChainHopProfileIds().map { profileId ->
                    profiles.firstOrNull { it.id == profileId } ?: return@let null
                }
            detectRelayChainTrustWarning(hops.map { it.toRelayTrustDomain() })
        }

/**
 * Ordered hop list for the multi-hop chain editor. Hop 0 is the entry, the last hop is the
 * exit, and the middle hops come from [ConnectionDraft.relayChainMiddleProfileIds]. The list is
 * always at least [RelayChainMinHopsUi] long (entry + exit) so the editor never under-runs the
 * bound; empty selections render as empty strings the user must fill.
 */
internal fun ConnectionDraft.relayChainHopProfileIds(): ImmutableList<String> =
    buildList {
        add(relayChainEntryProfileId)
        addAll(relayChainMiddleProfileIds)
        add(relayChainExitProfileId)
    }.toImmutableList()

/**
 * Rewrites the chain hops from an ordered list, folding hop 0 back into the entry field, the
 * last hop into the exit field, and everything between into [ConnectionDraft.relayChainMiddleProfileIds].
 * Out-of-range lists are clamped to [[RelayChainMinHopsUi], [RelayChainMaxHopsUi]] so the draft
 * can never represent an invalid hop count; the editor enforces the bound at the call site too.
 */
internal fun ConnectionDraft.withRelayChainHopProfileIds(hops: List<String>): ConnectionDraft {
    val clamped =
        when {
            hops.size < RelayChainMinHopsUi -> hops + List(RelayChainMinHopsUi - hops.size) { "" }
            hops.size > RelayChainMaxHopsUi -> hops.take(RelayChainMaxHopsUi)
            else -> hops
        }
    return copy(
        relayChainEntryProfileId = clamped.first(),
        relayChainExitProfileId = clamped.last(),
        relayChainMiddleProfileIds = clamped.subList(1, clamped.size - 1).toImmutableList(),
    )
}

/** Appends one empty hop before the exit, capped at [RelayChainMaxHopsUi]. No-op when full. */
internal fun ConnectionDraft.relayChainHopAdded(): ConnectionDraft {
    val hops = relayChainHopProfileIds()
    if (hops.size >= RelayChainMaxHopsUi) {
        return this
    }
    val withInserted = hops.toMutableList().apply { add(size - 1, "") }
    return withRelayChainHopProfileIds(withInserted)
}

/** Removes the hop at [index], floored at [RelayChainMinHopsUi]. No-op at the minimum. */
internal fun ConnectionDraft.relayChainHopRemoved(index: Int): ConnectionDraft {
    val hops = relayChainHopProfileIds()
    if (hops.size <= RelayChainMinHopsUi || index !in hops.indices) {
        return this
    }
    val withRemoved = hops.toMutableList().apply { removeAt(index) }
    return withRelayChainHopProfileIds(withRemoved)
}

/** Sets the profile id at [index] in the ordered hop list. */
internal fun ConnectionDraft.relayChainHopProfileIdChanged(
    index: Int,
    profileId: String,
): ConnectionDraft {
    val hops = relayChainHopProfileIds()
    if (index !in hops.indices) {
        return this
    }
    val updated = hops.toMutableList().apply { this[index] = profileId }
    return withRelayChainHopProfileIds(updated)
}

/** Moves the hop at [from] to [to], clamping both into range. No-op when out of bounds. */
internal fun ConnectionDraft.relayChainHopMoved(
    from: Int,
    to: Int,
): ConnectionDraft {
    val hops = relayChainHopProfileIds()
    if (from !in hops.indices || to !in hops.indices || from == to) {
        return this
    }
    val reordered =
        hops.toMutableList().apply {
            val moved = removeAt(from)
            add(to, moved)
        }
    return withRelayChainHopProfileIds(reordered)
}

private val RelayKindLabels: Map<String, String> =
    mapOf(
        RelayKindVlessReality to "VLESS + Reality",
        RelayKindCloudflareTunnel to "Cloudflare Tunnel",
        RelayKindHysteria2 to "Hysteria2",
        RelayKindMasque to "MASQUE",
        RelayKindNaiveProxy to "NaiveProxy",
        RelayKindTuicV5 to "TUIC v5",
        RelayKindShadowTlsV3 to "ShadowTLS v3",
        RelayKindTrojan to "Trojan",
        RelayKindAnyTls to "AnyTLS",
        RelayKindShadowsocks to "Shadowsocks",
        RelayKindSnell to "Snell",
        RelayKindSnowflake to "Snowflake",
        RelayKindWebTunnel to "WebTunnel",
        RelayKindObfs4 to "obfs4",
        RelayKindVless to "VLESS TLS",
        RelayKindGoogleAppsScript to "Google Apps Script",
        RelayKindMieru to "Mieru",
        RelayKindSsh to "SSH",
        RelayKindTor to "Tor",
    )

internal fun String.relayKindLabel(): String = RelayKindLabels[this] ?: this

private fun RelayProfileUiState.toRelayTrustDomain(): RelayTrustDomain =
    RelayTrustDomain(
        jurisdiction = jurisdiction,
        operatorName = operatorName,
    )
