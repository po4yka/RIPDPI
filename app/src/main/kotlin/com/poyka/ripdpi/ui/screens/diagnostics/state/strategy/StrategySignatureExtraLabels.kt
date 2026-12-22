package com.poyka.ripdpi.ui.screens.diagnostics.state.strategy

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import java.util.Locale

internal fun StringResolver.signatureHttpFakeProfileLabel(value: String): String =
    when (value.lowercase(Locale.US)) {
        "compat_default" -> getString(R.string.diagnostics_signature_compatibility_default)
        "iana_get" -> "IANA GET"
        "cloudflare_get" -> "Cloudflare GET"
        else -> value
    }

internal fun StringResolver.signatureTlsFakeProfileLabel(value: String): String =
    when (value.lowercase(Locale.US)) {
        "compat_default" -> getString(R.string.diagnostics_signature_compatibility_default)
        "iana_firefox" -> "IANA Firefox"
        "google_chrome" -> "Google Chrome"
        "vk_chrome" -> "VK Chrome"
        "sberbank_chrome" -> "Sberbank Chrome"
        "rutracker_kyber" -> "Rutracker Kyber"
        "bigsize_iana" -> "IANA bigsize"
        else -> value
    }

internal fun StringResolver.signatureUdpFakeProfileLabel(value: String): String =
    when (value.lowercase(Locale.US)) {
        "compat_default" -> getString(R.string.diagnostics_signature_compatibility_default)
        "zero_256" -> getString(R.string.diagnostics_signature_zero_blob_256)
        "zero_512" -> getString(R.string.diagnostics_signature_zero_blob_512)
        "dns_query" -> getString(R.string.diagnostics_signature_dns_query)
        "stun_binding" -> getString(R.string.diagnostics_signature_stun_binding)
        "wireguard_initiation" -> getString(R.string.diagnostics_signature_wireguard_initiation)
        "dht_get_peers" -> "DHT get_peers"
        else -> value
    }
