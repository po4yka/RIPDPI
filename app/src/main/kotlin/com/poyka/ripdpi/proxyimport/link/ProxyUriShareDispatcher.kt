package com.poyka.ripdpi.proxyimport.link

import com.poyka.ripdpi.data.subscription.uri.ProxyUriCodec
import com.poyka.ripdpi.proxyimport.ProxyImportRequest

/**
 * Classifies a single proxy share-link URI into a [ProxyImportRequest].
 *
 * This is the share-sheet handler's dispatch core: it delegates parsing to the shared
 * [ProxyUriCodec] and never throws — an unknown scheme or a structurally malformed URI
 * of a known scheme both resolve to [ProxyImportRequest.UnsupportedScheme] so the UI can
 * show a typed "unsupported scheme" error instead of crashing.
 */
object ProxyUriShareDispatcher {
    /**
     * Parses [uri] via [ProxyUriCodec] and wraps the result. The returned
     * [ProxyImportRequest.UnsupportedScheme.scheme] is a known, fixed scheme label when
     * one matches, or an empty string for input with no `scheme://` prefix.
     */
    fun dispatch(uri: String): ProxyImportRequest {
        val profile = ProxyUriCodec.parse(uri)
        if (profile != null) {
            return ProxyImportRequest.Profile(profile)
        }
        return ProxyImportRequest.UnsupportedScheme(schemeOf(uri))
    }

    /** Return only a known label. A syntactically plausible prefix can itself contain credentials. */
    internal fun schemeOf(uri: String): String {
        val trimmed = uri.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd !in 1..MaxSchemeLabelLength) return ""
        val candidate = trimmed.substring(0, schemeEnd).lowercase()
        return knownSchemeLabels.firstOrNull { it == candidate }.orEmpty()
    }

    private const val MaxSchemeLabelLength = 11
    private val knownSchemeLabels =
        setOf(
            "amneziawg",
            "anytls",
            "http",
            "https",
            "hy2",
            "hysteria2",
            "mieru",
            "mierus",
            "naive+https",
            "naive+quic",
            "ripdpi",
            "singbox",
            "sing-box",
            "ss",
            "ssh",
            "trojan",
            "tuic",
            "vless",
            "vpn",
        )
}
