package com.poyka.ripdpi.proxyimport.link

import com.poyka.ripdpi.data.awg.defaultAwgAllowedIps
import com.poyka.ripdpi.data.awg.toWgQuickConf
import com.poyka.ripdpi.data.subscription.uri.AmneziaWgUriCodec
import com.poyka.ripdpi.data.wireguard.WireGuardConfParser
import com.poyka.ripdpi.data.wireguard.toWgQuickConf
import com.poyka.ripdpi.proxyimport.PendingSubscriptionImportRequest
import com.poyka.ripdpi.proxyimport.ProxyImportRequest
import com.poyka.ripdpi.proxyimport.read.ByteOrderMark
import com.poyka.ripdpi.proxyimport.read.MaxImportFileBytes
import com.poyka.ripdpi.proxyimport.read.isWithinImportTextLimit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** What a block of imported text is. Shared by the QR scanner, the clipboard, and the share sheet. */
sealed interface ImportPayload {
    /** A single proxy share URI, parsed into a profile import request. */
    data class Profile(
        val request: ProxyImportRequest.Profile,
    ) : ImportPayload {
        // Most proxy profiles carry a UUID or password.
        override fun toString(): String = "Profile(<redacted>)"
    }

    /** A subscription link (`https://…` or a client subscription deep link). */
    data class Subscription(
        val request: PendingSubscriptionImportRequest,
    ) : ImportPayload

    /**
     * A WireGuard or AmneziaWG `.conf`: pasted or scanned text (the WireGuard and AmneziaWG
     * apps put the raw `.conf` in their QR codes), or unpacked from an AmneziaVPN `vpn://` key.
     * The editor validates it and reports a precise reason when it cannot be used.
     */
    data class WireGuardConf(
        val conf: String,
    ) : ImportPayload {
        // The conf carries the private key.
        override fun toString(): String = "WireGuardConf(conf=<redacted>)"
    }
}

/**
 * Classifies text from any import surface. Never throws, never logs the text. Tries, in
 * order: a proxy share URI ([ProxyUriShareDispatcher]), a subscription link
 * ([SubscriptionLinkClassifier]), an AmneziaVPN `vpn://` key ([AmneziaVpnKeyDecoder]),
 * an `amneziawg://` link ([AmneziaWgUriCodec], rendered back to `.conf` text), and a
 * `.conf` with Interface and Peer headers. The editor validates their contents.
 */
object ImportPayloadClassifier {
    /**
     * [maxBundleBytes] stays at the import-text bound on the main thread; only a caller that
     * classifies off the main thread (a read file) raises it to the subscription bound.
     */
    fun classify(
        text: String,
        maxBundleBytes: Int = MaxImportFileBytes,
    ): ImportPayload? =
        localBundle(text, maxBundleBytes)?.let(ImportPayload::Subscription)
            ?: text
                .takeIf(::isWithinImportTextLimit)
                ?.let { it.trim().removePrefix(ByteOrderMark).trim() }
                ?.takeIf { it.isNotEmpty() }
                ?.let(::classifyText)

    private fun classifyText(trimmed: String): ImportPayload? =
        (ProxyUriShareDispatcher.dispatch(trimmed) as? ProxyImportRequest.Profile)?.let(ImportPayload::Profile)
            ?: SubscriptionLinkClassifier.classify(trimmed)?.let(ImportPayload::Subscription)
            ?: embeddedShareProfile(trimmed)?.let(ImportPayload::Profile)
            ?: AmneziaVpnKeyDecoder.confFromKey(trimmed)?.let(::boundedConf)
            ?: amneziaWgConf(trimmed)?.let(::boundedConf)
            ?: trimmed.takeIf(WireGuardConfParser::hasInterfaceAndPeerSections)?.let(ImportPayload::WireGuardConf)

    /**
     * Raw RIPDPI bundle JSON (a top-level object with a `ripdpi` block). Any schema version is
     * routed here so the import rejects it with the same error as the HTTPS path.
     */
    private fun localBundle(
        text: String,
        maxBytes: Int,
    ): PendingSubscriptionImportRequest? {
        // Cheap prefix check before any size or JSON work.
        val json =
            text
                .takeIf {
                    it
                        .trimStart()
                        .removePrefix(ByteOrderMark)
                        .trimStart()
                        .startsWith('{')
                }?.takeIf { isWithinImportTextLimit(it, maxBytes) }
                ?.let { it.trim().removePrefix(ByteOrderMark).trim() }
        val root = json?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() as? JsonObject }
        return json
            ?.takeIf { root?.get("ripdpi") is JsonObject }
            ?.let { PendingSubscriptionImportRequest("", "", false, bundle = it) }
    }

    private fun boundedConf(text: String): ImportPayload.WireGuardConf? =
        text.takeIf(::isWithinImportTextLimit)?.let(ImportPayload::WireGuardConf)

    private fun amneziaWgConf(text: String): String? =
        try {
            AmneziaWgUriCodec.decode(text)?.let { profile ->
                // Materialize the URI default before crossing into the conf route policy.
                val routes = profile.allowedIps.ifEmpty { defaultAwgAllowedIps(profile.address.any { ':' in it }) }
                profile.copy(allowedIps = routes).toWgQuickConf()
            }
        } catch (_: IllegalArgumentException) {
            null
        }

    /** `v2rayng://install-config?url=vless://…` carries a share link, not a subscription URL. */
    internal fun embeddedShareProfile(text: String): ProxyImportRequest.Profile? =
        parseImportDeepLinkUri(text)
            ?.takeIf {
                it.scheme.equals("v2rayng", ignoreCase = true) &&
                    it.rawAuthority.equals("install-config", ignoreCase = true)
            }?.importQueryParameters()
            ?.get("url")
            ?.let { ProxyUriShareDispatcher.dispatch(it) as? ProxyImportRequest.Profile }
}

/** Outcome of classifying a QR-decoded text payload. */
sealed interface ScannerScanResult {
    /** The payload is something RIPDPI can import. */
    data class Recognized(
        val payload: ImportPayload,
    ) : ScannerScanResult

    /**
     * The payload is not importable.
     *
     * @property redactedPreview a fixed marker that never contains input text or credentials.
     */
    data class Invalid(
        val redactedPreview: String,
    ) : ScannerScanResult
}

/**
 * Classifies QR-scanner decoded text through [ImportPayloadClassifier]. Shared by the live
 * CameraX path and the image-file fallback so both behave identically.
 */
object ScannerUriDispatcher {
    /** Never throws; an unknown payload yields [ScannerScanResult.Invalid] with a redacted preview. */
    fun dispatch(payload: String): ScannerScanResult =
        ImportPayloadClassifier.classify(payload)?.let(ScannerScanResult::Recognized)
            ?: ScannerScanResult.Invalid("<redacted>")
}
