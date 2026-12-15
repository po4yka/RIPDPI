package com.poyka.ripdpi.data.subscription.format

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.relay.Hysteria2SalamanderMinKeyBytes
import com.poyka.ripdpi.data.relay.RelayVlessFlowVision
import com.poyka.ripdpi.data.relay.RelayVlessFlowVisionUdp443
import com.poyka.ripdpi.data.relay.isValidShadowsocksCredentials
import com.poyka.ripdpi.data.relay.normalizeHysteria2PinSha256
import com.poyka.ripdpi.data.strategy.normalizeImportedTlsFingerprint
import com.poyka.ripdpi.data.subscription.protocol.clashHysteria2PortHopping
import java.util.UUID

/**
 * A node entry in a Clash `proxies:` array that could not be mapped to a
 * [ProxyProfile]. Carries the failing node index so the caller can surface a
 * precise, non-fatal diagnostic instead of a fatal stack trace.
 */
data class SubscriptionParseError(
    val nodeIndex: Int,
    val reason: String,
)

/** Outcome of a [ClashSubscriptionParser] run: mapped profiles plus per-node errors. */
data class ClashSubscriptionResult(
    val profiles: List<ProxyProfile>,
    val errors: List<SubscriptionParseError>,
)

/**
 * Parses the `proxies:` array of a Clash / Clash.Meta YAML subscription into
 * [ProxyProfile] records.
 *
 * Detection mirrors NekoBox's `RawUpdater.parseRaw()`: a payload is treated as
 * Clash YAML when it carries a top-level `proxies:` key. Each entry is
 * dispatched on its `type:` field; `ss`, `vless`, `trojan`,
 * `hysteria2`, `anytls` map to first-class [ProxyProfile] subtypes, every other type
 * (`socks5`, `http`, `vmess`, `hysteria`, `tuic`, …) round-trips as
 * [ProxyProfile.RawConfig]. Unknown keys on a node are ignored. Routing
 * sections (`rules:`, `proxy-groups:`) are not consulted.
 */
object ClashSubscriptionParser {
    private val yaml = Yaml.default

    /** True when [payload] carries a top-level `proxies:` key (the Clash marker). */
    @Suppress("ReturnCount")
    fun looksLikeClash(payload: String): Boolean {
        val node = runCatching { yaml.parseToYamlNode(payload) }.getOrNull() ?: return false
        val map = node as? YamlMap ?: return false
        return map.entries.keys.any { it.content == "proxies" }
    }

    /**
     * Parses [payload] into a [ClashSubscriptionResult]. Every produced
     * [ProxyProfile] is stamped with [groupId]. Never throws: a non-Clash or
     * malformed payload comes back as an empty result with a populated
     * [ClashSubscriptionResult.errors] list.
     */
    @Suppress("ReturnCount")
    fun parse(
        payload: String,
        groupId: String,
    ): ClashSubscriptionResult {
        val root =
            runCatching { yaml.parseToYamlNode(payload) }.getOrNull()
                ?: return failure("payload is not valid YAML")
        val rootMap = root as? YamlMap ?: return failure("payload is not a Clash document")
        if (rootMap.entries.keys.none { it.content == "proxies" }) {
            return failure("missing top-level 'proxies' key")
        }
        val proxies =
            runCatching { rootMap.get<YamlList>("proxies") }.getOrNull()
                ?: return failure("'proxies' is not a list")

        val profiles = mutableListOf<ProxyProfile>()
        val errors = mutableListOf<SubscriptionParseError>()
        proxies.items.forEachIndexed { index, item ->
            val nodeMap = item as? YamlMap
            if (nodeMap == null) {
                errors += SubscriptionParseError(nodeIndex = index, reason = "node is not a mapping")
                return@forEachIndexed
            }
            val result = runCatching { mapNode(nodeMap, index, groupId) }
            val profile = result.getOrNull()
            if (profile != null) {
                profiles += profile
            } else {
                errors +=
                    SubscriptionParseError(
                        nodeIndex = index,
                        reason = result.exceptionOrNull()?.message ?: "node could not be mapped",
                    )
            }
        }
        return ClashSubscriptionResult(profiles = profiles, errors = errors)
    }

    private fun mapNode(
        node: YamlMap,
        index: Int,
        groupId: String,
    ): ProxyProfile {
        val type = node.string("type") ?: error("node $index missing 'type'")
        val name = node.string("name") ?: node.string("server") ?: "node-$index"
        return when (type.lowercase()) {
            "ss", "shadowsocks" -> {
                // SIP003 plugins (obfs, v2ray-plugin) need a transport RIPDPI does not bundle.
                require(node.string("plugin") == null) { "node $index ss uses an unsupported plugin" }
                val method =
                    node.string("cipher") ?: node.string("method")
                        ?: error("node $index ss missing 'cipher'")
                val password = node.requireString("password", index)
                require(isValidShadowsocksCredentials(method, password)) {
                    "node $index ss has an unsupported cipher or invalid key"
                }
                ProxyProfile.Shadowsocks(
                    id = newId(),
                    displayName = name,
                    groupId = groupId,
                    server = node.requireString("server", index),
                    serverPort = node.requirePort("port", index),
                    method = method,
                    password = password,
                )
            }

            "vless" -> {
                mapVlessNode(node, index, groupId, name)
            }

            "trojan" -> {
                requireTcpNetwork(node.string("network"), index, "trojan")
                // The native trojan client is TLS-only with certificate verification always on.
                require(node.entries.keys.none { it.content in unsupportedTrojanOptions }) {
                    "node $index trojan uses unsupported connection options"
                }
                require(!node.string("skip-cert-verify").equals("true", ignoreCase = true)) {
                    "node $index trojan skips certificate verification"
                }
                ProxyProfile.Trojan(
                    id = newId(),
                    displayName = name,
                    groupId = groupId,
                    server = node.requireString("server", index),
                    serverPort = node.requirePort("port", index),
                    password = node.requireString("password", index),
                    serverName = node.string("sni") ?: node.string("servername"),
                )
            }

            "hysteria2", "hy2" -> {
                mapHysteria2Node(node, index, groupId, name)
            }

            "anytls" -> {
                val server = node.requireString("server", index)
                // `fingerprint` is the certificate pin (SHA-256). skip-cert-verify is safe only with
                // one; without it the profile could never pass full verification, so the node is
                // rejected. A malformed pin rejects the node too instead of dropping the check.
                val pinSha256 =
                    node.string("fingerprint")?.takeIf { it.isNotBlank() }?.let { raw ->
                        requireNotNull(normalizeHysteria2PinSha256(raw)) {
                            "node $index anytls fingerprint is not a SHA-256 certificate pin"
                        }
                    }
                require(node.string("skip-cert-verify")?.toBooleanStrictOrNull() != true || pinSha256 != null) {
                    "node $index anytls skip-cert-verify needs a fingerprint pin"
                }
                ProxyProfile.AnyTls(
                    id = newId(),
                    displayName = name,
                    groupId = groupId,
                    server = server,
                    serverPort = node.requirePort("port", index),
                    serverName = node.string("sni") ?: node.string("servername") ?: server,
                    password = node.requireString("password", index),
                    pinSha256 = pinSha256,
                )
            }

            else -> {
                // socks5, http, vmess, trojan-go, hysteria (v1), tuic, … — no
                // first-class subtype, so round-trip the node as an opaque raw config.
                ProxyProfile.RawConfig(
                    id = newId(),
                    displayName = name,
                    groupId = groupId,
                    config = yaml.encodeToString(YamlNode.serializer(), node),
                )
            }
        }
    }

    private fun mapHysteria2Node(
        node: YamlMap,
        index: Int,
        groupId: String,
        name: String,
    ): ProxyProfile.Hysteria2 {
        val hopping = clashHysteria2PortHopping(node)
        val port =
            if (node.entries.keys.any { it.content == "port" }) {
                node.requirePort("port", index)
            } else {
                requireNotNull(hopping?.firstPort) { "Hysteria requires a port or hopping ports" }
            }
        val obfsType = node.string("obfs")
        require(obfsType == null || obfsType.equals("salamander", ignoreCase = true)) {
            "node $index hysteria2 uses unsupported obfs '$obfsType'"
        }
        // mihomo reads obfs-password only for salamander; the wire key needs >= 4 bytes.
        val obfsPassword =
            if (obfsType != null) {
                node.string("obfs-password").also {
                    require(it != null && it.toByteArray().size >= Hysteria2SalamanderMinKeyBytes) {
                        "node $index hysteria2 salamander obfs needs an obfs-password of at least " +
                            "$Hysteria2SalamanderMinKeyBytes bytes"
                    }
                }
            } else {
                null
            }
        // REL-3: `fingerprint` is the mihomo certificate pin (SHA-256 of the
        // server certificate). Mihomo uses it instead of CA validation, so a
        // pinned node becomes insecure + pin. A malformed pin rejects the
        // node; dropping it would leave an accept-any-certificate profile.
        val pinSha256 =
            node.string("fingerprint")?.takeIf { it.isNotBlank() }?.let { raw ->
                requireNotNull(normalizeHysteria2PinSha256(raw)) {
                    "node $index hysteria2 fingerprint is not a SHA-256 certificate pin"
                }
            }
        val skipCertVerify = node.string("skip-cert-verify")?.toBooleanStrictOrNull()
        return ProxyProfile.Hysteria2(
            id = newId(),
            displayName = name,
            groupId = groupId,
            server = node.requireString("server", index),
            serverPort = port,
            password = node.requireString("password", index),
            serverName = node.string("sni") ?: node.string("servername"),
            obfsPassword = obfsPassword,
            insecure = if (pinSha256 != null) true else skipCertVerify,
            pinSha256 = pinSha256,
            portHopping = hopping,
        )
    }

    private fun mapVlessNode(
        node: YamlMap,
        index: Int,
        groupId: String,
        name: String,
    ): ProxyProfile {
        requireTcpNetwork(node.string("network"), index, "vless")
        require(node.supportsVlessFraming()) { "node $index vless uses unsupported framing" }
        require(node.entries.keys.none { it.content == "dialer-proxy" }) {
            "node $index vless uses unsupported dialer-proxy"
        }
        val server = node.requireString("server", index)
        val serverPort = node.requirePort("port", index)
        val uuid = node.requireString("uuid", index)
        val udpEnabled =
            node.get<YamlNode>("udp")?.let {
                (it as? YamlScalar)?.content?.toBooleanStrictOrNull() ?: error("node $index vless has invalid udp")
            } ?: false
        // Detect REALITY: reality-opts.public-key is non-empty.
        val realityPublicKey = node.nestedString("reality-opts", "public-key")
        val fingerprint = node.string("client-fingerprint")
        require(fingerprint == null || normalizeImportedTlsFingerprint(fingerprint) != null) {
            "node $index vless uses unsupported client fingerprint"
        }
        return if (!realityPublicKey.isNullOrBlank()) {
            ProxyProfile.VlessReality(
                id = newId(),
                displayName = name,
                groupId = groupId,
                server = server,
                serverPort = serverPort,
                uuid = uuid,
                udpEnabled = udpEnabled,
                realityPublicKey = realityPublicKey,
                realityShortId = node.nestedString("reality-opts", "short-id").orEmpty(),
                serverName = node.string("servername") ?: node.string("sni") ?: server,
                flow =
                    when (val flow = node.getScalar("flow")?.content.orEmpty()) {
                        RelayVlessFlowVision -> if (udpEnabled) RelayVlessFlowVisionUdp443 else flow
                        else -> flow
                    },
                fingerprint = fingerprint,
            )
        } else {
            ProxyProfile.Vless(
                id = newId(),
                displayName = name,
                groupId = groupId,
                server = server,
                serverPort = serverPort,
                uuid = uuid,
                udpEnabled = udpEnabled,
            )
        }
    }

    private fun YamlMap.supportsVlessFraming(): Boolean =
        entries.all { (key, value) ->
            when (key.content) {
                "encryption" -> (value as? YamlScalar)?.content in setOf("", "none")
                "packet-addr" -> (value as? YamlScalar)?.content == "false"
                "packet-encoding" -> (value as? YamlScalar)?.content == "xudp"
                "smux" -> value is YamlMap && value.isSmuxDisabled()
                else -> true
            }
        }

    private fun YamlMap.isSmuxDisabled(): Boolean =
        entries.all { (name, flag) -> name.content != "enabled" || (flag as? YamlScalar)?.content == "false" }

    private fun YamlMap.string(key: String): String? =
        runCatching { getScalar(key)?.content }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun YamlMap.nestedString(
        mapKey: String,
        valueKey: String,
    ): String? = runCatching { (get<YamlMap>(mapKey))?.string(valueKey) }.getOrNull()

    private fun YamlMap.requireString(
        key: String,
        index: Int,
    ): String = string(key) ?: error("node $index missing '$key'")

    private fun YamlMap.requirePort(
        key: String,
        index: Int,
    ): Int =
        string(key)?.toIntOrNull()?.takeIf { it > 0 }
            ?: error("node $index missing or invalid '$key'")

    private fun newId(): String = UUID.randomUUID().toString()
}

private val unsupportedTrojanOptions =
    setOf("fingerprint", "alpn", "ss-opts", "client-fingerprint", "dialer-proxy", "reality-opts")

private fun failure(reason: String): ClashSubscriptionResult =
    ClashSubscriptionResult(
        profiles = emptyList(),
        errors = listOf(SubscriptionParseError(nodeIndex = -1, reason = reason)),
    )

/** The Clash trojan and VLESS mappings keep no transport options, so only plain TCP imports. */
private fun requireTcpNetwork(
    network: String?,
    index: Int,
    type: String,
) {
    require(network == null || network.equals("tcp", ignoreCase = true)) {
        "node $index $type uses unsupported network '$network'"
    }
}
