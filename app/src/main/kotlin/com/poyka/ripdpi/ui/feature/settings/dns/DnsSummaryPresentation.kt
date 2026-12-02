package com.poyka.ripdpi.ui.feature.settings.dns

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft

@Composable
internal fun DnsUiState.localizedSummary(): String =
    AndroidStringResolver(LocalContext.current).dnsSummaryLabel(dnsMode, dnsProviderId, encryptedDnsProtocol, dnsIp)

@Composable
internal fun ConnectionDraft.localizedDnsSummary(): String =
    AndroidStringResolver(LocalContext.current).dnsSummaryLabel(this)
