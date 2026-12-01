package com.poyka.ripdpi.ui.screens.awg

import com.poyka.ripdpi.data.profile.wireguard.AmneziaWgConfig
import com.poyka.ripdpi.data.profile.wireguard.AmneziaWgParameters
import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import com.poyka.ripdpi.data.profile.wireguard.AwgCohortCatalogData
import com.poyka.ripdpi.data.profile.wireguard.AwgProfileForm
import com.poyka.ripdpi.data.profile.wireguard.WireGuardConfModel
import com.poyka.ripdpi.data.profile.wireguard.WireGuardConfParser
import com.poyka.ripdpi.data.profile.wireguard.WireGuardConfUnknownKeyException
import com.poyka.ripdpi.data.profile.wireguard.matchCohortForConf
import com.poyka.ripdpi.proxyimport.isWithinImportTextLimit

/**
 * Imports a WireGuard or AmneziaWG `.conf` through [WireGuardConfParser]. A plain
 * WireGuard config becomes an AmneziaWG profile with no obfuscation (`Jc`/`S` = 0,
 * `H1`-`H4` = 1-4), which is the same wire protocol. When the parsed obfuscation params
 * byte-match a [catalog] preset the editor locks onto that cohort, otherwise it lands on
 * `Custom`. Only the first `[Peer]` is used; [AwgConfImport.Imported.ignoredPeerCount]
 * reports the rest so the screen can say so.
 */
fun AmneziaWgEditorState.importConf(
    conf: String,
    catalog: AwgCohortCatalogData,
): AwgConfImport {
    if (!isWithinImportTextLimit(conf) || conf.isBlank()) {
        return AwgConfImport.Failed(AwgConfImportFailure.UNREADABLE)
    }
    return try {
        val parsed = WireGuardConfParser.parse(conf)
        if ((parsed.interfaceSection.listenPort ?: 0) != 0) {
            AwgConfImport.Failed(AwgConfImportFailure.UNSUPPORTED_LISTEN_PORT)
        } else {
            imported(parsed, catalog)
        }
    } catch (_: WireGuardConfUnknownKeyException) {
        AwgConfImport.Failed(AwgConfImportFailure.UNSUPPORTED_OPTION)
    } catch (_: IllegalArgumentException) {
        AwgConfImport.Failed(AwgConfImportFailure.INVALID)
    }
}

private fun AmneziaWgEditorState.imported(
    parsed: WireGuardConfModel,
    catalog: AwgCohortCatalogData,
): AwgConfImport.Imported {
    val awg = (parsed as? AmneziaWgConfig)?.awg ?: AmneziaWgParameters()
    val cohortId = matchCohortForConf(parsed, catalog)
    val nextForm = buildFormFromConf(parsed, awg, cohortId)
    // obfuscationRawText() seeds the S/H/I raw text from the freshly-built
    // form, so the I-fields parsed into the form above are covered here too.
    // transportRawText() seeds the non-column fields (Address/DNS/MTU/
    // AllowedIPs/Keepalive) that the parser retains but buildFormFromConf does
    // not carry as form columns — without these a pasted .conf left Address
    // blank (blocking activation) and silently discarded DNS/AllowedIPs/MTU
    // (audit P1-12).
    val nextRaw =
        nextForm.identityRawText() + nextForm.obfuscationRawText() + transportRawText(parsed)
    val editor =
        copy(
            form = nextForm,
            rawTextByField = rawTextByField + nextRaw,
            obfuscationLocked = cohortId != AwgProfileForm.CUSTOM_COHORT_ID,
        )
    return AwgConfImport.Imported(
        editor = editor,
        ignoredPeerCount = (parsed.peers.size - 1).coerceAtLeast(0),
        ignoredOptions = parsed.interfaceSection.ignoredOptions,
    )
}

private fun AmneziaWgEditorState.transportRawText(parsed: WireGuardConfModel): Map<AwgEditorField, String> {
    val iface = parsed.interfaceSection
    val peer = parsed.peers.firstOrNull()
    return buildMap {
        put(AwgEditorField.ADDRESS, iface.address.joinToString(", "))
        put(AwgEditorField.DNS, iface.dns.joinToString(", "))
        put(AwgEditorField.MTU, iface.mtu?.toString().orEmpty())
        // An omitted .conf route list is empty. The manual editor uses a default
        // policy only when this field has not been set at all.
        put(AwgEditorField.ALLOWED_IPS, peer?.allowedIps.orEmpty().joinToString(", "))
        put(
            AwgEditorField.PERSISTENT_KEEPALIVE,
            peer
                ?.persistentKeepalive
                ?.let { low ->
                    peer.persistentKeepaliveMax?.let { "$low-$it" } ?: "$low"
                }.orEmpty(),
        )
    }
}

private fun AmneziaWgEditorState.buildFormFromConf(
    parsed: WireGuardConfModel,
    awg: AmneziaWgParameters,
    cohortId: String,
): AwgProfileForm {
    val peer = parsed.peers.firstOrNull()
    val endpoint = peer?.endpoint.orEmpty()
    val authority = endpoint.substringBeforeLast(':', endpoint)
    val host = authority.removeSurrounding("[", "]")
    // A file Endpoint uses brackets exactly when its host is IPv6.
    val port =
        if ((':' in host) == (host != authority)) {
            endpoint.substringAfterLast(':', "").toIntOrNull() ?: 0
        } else {
            0
        }
    return form.copy(
        wireProfile = awg.wireProfile,
        interfacePrivateKey = parsed.interfaceSection.privateKey,
        peerPublicKey = peer?.publicKey.orEmpty(),
        presharedKey = peer?.presharedKey.orEmpty(),
        server = host,
        serverPort = port,
        carrier = AwgActivationRequest.CARRIER_UDP,
        carrierWsUrl = "",
        jc = awg.jc ?: 0,
        jmin = awg.jmin ?: 0,
        jmax = awg.jmax ?: 0,
        s1 = awg.s1 ?: 0,
        s2 = awg.s2 ?: 0,
        s3 = awg.s3 ?: 0,
        s4 = awg.s4 ?: 0,
        h1 = awg.h1 ?: "1",
        h2 = awg.h2 ?: "2",
        h3 = awg.h3 ?: "3",
        h4 = awg.h4 ?: "4",
        i1 = awg.i1.orEmpty(),
        i2 = awg.i2.orEmpty(),
        i3 = awg.i3.orEmpty(),
        i4 = awg.i4.orEmpty(),
        i5 = awg.i5.orEmpty(),
        v3 = awg.v3,
        cohortId = cohortId,
    )
}

/** Why a `.conf` could not fill the editor. */
enum class AwgConfImportFailure {
    /** The file could not be read, was empty, too large, or not text. */
    UNREADABLE,

    /** The text is not a WireGuard / AmneziaWG config RIPDPI can parse. */
    INVALID,

    /** The config contains an unrecognised option. */
    UNSUPPORTED_OPTION,

    /** The config requests a fixed local port, which the editor cannot apply. */
    UNSUPPORTED_LISTEN_PORT,

    /** The config names another server than the subscription profile it would update. */
    SUBSCRIPTION_SERVER_MISMATCH,
}

/** Outcome of [AmneziaWgEditorState.importConf]. */
sealed interface AwgConfImport {
    data class Imported(
        val editor: AmneziaWgEditorState,
        val ignoredPeerCount: Int,
        val ignoredOptions: List<String>,
    ) : AwgConfImport

    data class Failed(
        val reason: AwgConfImportFailure,
    ) : AwgConfImport
}
