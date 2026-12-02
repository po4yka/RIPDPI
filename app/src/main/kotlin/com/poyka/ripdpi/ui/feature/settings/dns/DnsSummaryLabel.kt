package com.poyka.ripdpi.ui.feature.settings.dns

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.dnsProviderById
import com.poyka.ripdpi.data.dns.protocolDisplayName
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft

/**
 * The one user-visible resolver summary ("Encrypted DNS · Cloudflare (DoH)"). Every screen uses it;
 * `ActiveDnsSettings.summary()` in core stays English for non-UI strategy labels.
 */
internal fun StringResolver.dnsSummaryLabel(
    dnsMode: String,
    dnsProviderId: String,
    encryptedDnsProtocol: String,
    dnsIp: String,
): String =
    if (dnsMode == DnsModeEncrypted) {
        val provider = dnsProviderById(dnsProviderId)?.displayName ?: getString(R.string.dns_custom_title)
        "${getString(R.string.dns_mode_doh)} · $provider (${protocolDisplayName(encryptedDnsProtocol)})"
    } else {
        "${getString(R.string.dns_mode_plain)} · $dnsIp"
    }

internal fun StringResolver.dnsSummaryLabel(draft: ConnectionDraft): String =
    dnsSummaryLabel(draft.dnsMode, draft.dnsProviderId, draft.encryptedDnsProtocol, draft.dnsIp)
