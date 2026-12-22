package com.poyka.ripdpi.ui.feature.connection.relay

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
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
import com.poyka.ripdpi.service.relay.kind.relayKindLabels
import com.poyka.ripdpi.ui.navigation.Route

internal data class RelayChipSectionModel(
    val key: String,
    val titleRes: Int,
    val chips: List<RelayChipOption>,
)

internal data class RelayChipOption(
    val kind: String,
    val labelRes: Int? = null,
    val label: String? = null,
)

internal fun relayProtocolSections(): List<RelayChipSectionModel> =
    listOf(
        RelayChipSectionModel(
            key = "tls-transports",
            titleRes = R.string.config_relay_protocol_section_tls,
            chips =
                listOf(
                    RelayChipOption(RelayKindVlessReality, labelRes = R.string.config_relay_kind_vless),
                    RelayChipOption(RelayKindVless, label = "VLESS TLS"),
                    RelayChipOption(RelayKindTrojan, label = "Trojan"),
                    RelayChipOption(RelayKindGoogleAppsScript, label = "Apps Script"),
                    RelayChipOption(RelayKindAnyTls, label = "AnyTLS"),
                    RelayChipOption(RelayKindCloudflareTunnel, labelRes = R.string.config_relay_kind_cloudflare_tunnel),
                    RelayChipOption(RelayKindNaiveProxy, labelRes = R.string.relay_kind_naiveproxy_label),
                    RelayChipOption(RelayKindShadowTlsV3, labelRes = R.string.relay_kind_shadowtls_v3_label),
                ),
        ),
        RelayChipSectionModel(
            key = "proxy-transports",
            titleRes = R.string.config_relay_protocol_section_proxy,
            chips =
                listOf(
                    RelayChipOption(RelayKindShadowsocks, label = "Shadowsocks"),
                    RelayChipOption(RelayKindSnell, label = "Snell"),
                ),
        ),
        RelayChipSectionModel(
            key = "quic-transports",
            titleRes = R.string.config_relay_protocol_section_quic,
            chips =
                listOf(
                    RelayChipOption(RelayKindHysteria2, labelRes = R.string.config_relay_kind_hysteria2),
                    RelayChipOption(RelayKindMasque, labelRes = R.string.config_relay_kind_masque),
                    RelayChipOption(RelayKindTuicV5, labelRes = R.string.relay_kind_tuic_v5_label),
                    RelayChipOption(RelayKindChainRelay, labelRes = R.string.config_relay_kind_chain),
                ),
        ),
        RelayChipSectionModel(
            key = "tor",
            titleRes = R.string.config_relay_protocol_section_tor,
            chips = listOf(RelayChipOption(RelayKindTor, labelRes = R.string.config_relay_protocol_section_tor)),
        ),
    )

@Composable
internal fun modeEditorRelayKindLabel(kind: String): String? {
    val chip = relayProtocolSections().flatMap { it.chips }.firstOrNull { it.kind == kind } ?: return null
    return chip.labelRes?.let { stringResource(it) } ?: chip.label
}

internal fun isModeEditorRelayKindSupported(kind: String): Boolean =
    kind in setOf(RelayKindObfs4, RelayKindSnowflake, RelayKindWebTunnel) ||
        relayProtocolSections().any { section -> section.chips.any { it.kind == kind } }

internal val DedicatedRelayEditors: Map<String, Route> =
    mapOf(
        RelayKindAnyTls to Route.AnyTlsProfile,
        RelayKindMieru to Route.MieruProfile,
        RelayKindSsh to Route.SshProfile,
    )

internal fun relayKindHasEditor(kind: String): Boolean =
    kind in DedicatedRelayEditors || isModeEditorRelayKindSupported(kind)

internal fun addableRelayKinds(): List<Pair<String, String>> = relayKindLabels().filter { relayKindHasEditor(it.first) }
