package com.poyka.ripdpi.data.profile.wireguard

import com.poyka.ripdpi.data.secret.redacted
import kotlinx.serialization.Serializable

/**
 * A complete, shareable AmneziaWG profile: the per-device WireGuard identity
 * plus the AmneziaWG obfuscation field set.
 *
 * This is the model the `amneziawg://` share URI
 * ([com.poyka.ripdpi.data.subscription.uri.AmneziaWgUriCodec]) encodes and decodes. Unlike
 * [AmneziaWgConfig] — which mirrors the `.conf` INI structure with separate
 * `[Interface]` / `[Peer]` sections — this is a flattened single-peer shape
 * because a share URI carries exactly one endpoint.
 *
 * - [privateKey] / [publicKey] / [presharedKey] are base64 key material exactly
 *   as they appear in a `.conf`.
 * - [address], [allowedIps], and [dns] are CIDR / IP lists ([address] is the
 *   `[Interface] Address`).
 * - [persistentKeepalive] / [persistentKeepaliveMax] are the `[Peer]
 *   PersistentKeepalive` value or AWG 3.x `lo-hi` range (max null = fixed).
 * - [awg] carries the obfuscation parameters; an empty [AmneziaWgParameters]
 *   means a vanilla WireGuard peer shared over the AmneziaWG scheme.
 */
@Serializable
data class AmneziaWgProfile(
    val name: String,
    val host: String,
    val port: Int,
    val privateKey: String,
    val publicKey: String,
    val presharedKey: String? = null,
    val allowedIps: List<String> = emptyList(),
    val dns: List<String> = emptyList(),
    val mtu: Int? = null,
    val awg: AmneziaWgParameters = AmneziaWgParameters(),
    val address: List<String> = emptyList(),
    val persistentKeepalive: Int? = null,
    val persistentKeepaliveMax: Int? = null,
) {
    /** Keys, the host, the name (it can be the host) and tunnel addresses show only their presence. */
    override fun toString(): String =
        "AmneziaWgProfile(name=${redacted(
            name,
        )}, host=${redacted(host)}, port=$port, privateKey=${redacted(privateKey)}, " +
            "publicKey=$publicKey, presharedKey=${redacted(presharedKey)}, allowedIps=$allowedIps, dns=$dns, " +
            "mtu=$mtu, awg=$awg, address=${redacted(address)}, persistentKeepalive=$persistentKeepalive, " +
            "persistentKeepaliveMax=$persistentKeepaliveMax)"
}
