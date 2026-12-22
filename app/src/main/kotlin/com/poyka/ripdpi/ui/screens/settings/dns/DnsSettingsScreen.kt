package com.poyka.ripdpi.ui.screens.settings.dns

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.defaultEncryptedDnsPort
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.components.feedback.AdvancedSection
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.feedback.unsavedChangesBack
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScaffoldWidth
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverFields
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground
import kotlinx.collections.immutable.toImmutableList

internal class DnsSettingsExtras(
    val onSaveTlsRoots: (String) -> Unit = {},
    val onSendDnsThroughRelay: () -> Unit = {},
    val localNetworkDns: @Composable () -> Unit = {},
)

@Composable
internal fun DnsSettingsScreen(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onModeSelected: (String) -> Unit,
    onProtocolSelected: (String) -> Unit,
    onResolverSelected: (DnsResolverOption) -> Unit,
    onSaveCustomDoh: (String, List<String>) -> Unit,
    onSaveCustomDot: (String, String, Int, String, List<String>) -> Unit,
    onSaveCustomDnsCrypt: (String, Int, String, String, List<String>) -> Unit,
    onSaveCustomOdoh: (OdohResolverFields, List<String>) -> Unit,
    onSavePlainDns: (String) -> Unit,
    onIpv6Changed: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    extras: DnsSettingsExtras = DnsSettingsExtras(),
    noticeBanner: @Composable (ScrollState) -> Unit = {},
) {
    var draftProtocol by rememberSaveable(uiState.dns.encryptedDnsProtocol) { mutableStateOf<String?>(null) }
    val editorUiState =
        draftProtocol?.let { protocol ->
            // Another protocol's saved port never carries over: the draft starts at the new protocol's default.
            val port =
                uiState.dns.encryptedDnsPort.takeIf { protocol == uiState.dns.encryptedDnsProtocol }
                    ?: defaultEncryptedDnsPort(protocol)
            uiState.copy(dns = uiState.dns.copy(encryptedDnsProtocol = protocol, encryptedDnsPort = port))
        } ?: uiState
    val input = rememberDnsSettingsInputState(editorUiState.dns)
    val validation =
        rememberDnsSettingsValidation(
            dns = uiState.dns,
            selectedProtocol = editorUiState.dns.encryptedDnsProtocol,
            input = input,
            ipv6Enabled = uiState.ipv6Enable,
            vpnMode = uiState.isVpn,
        )
    val selectedResolver = selectedResolverOption(uiState.dns)

    val tlsRoots = rememberTlsRootsField(uiState.dns.tlsRootsPem)
    val showsTlsRoots = uiState.dns.showsTlsRoots(uiState.isVpn)
    val dirty =
        input.dirty || editorUiState.dns.encryptedDnsProtocol != uiState.dns.encryptedDnsProtocol ||
            (showsTlsRoots && tlsRoots.changed)
    val scrollState = rememberScrollState()
    RipDpiContentScreenScaffold(
        scrollState = scrollState,
        modifier =
            modifier
                .ripDpiTestTag(RipDpiTestTags.screen(Route.DnsSettings))
                .fillMaxSize()
                .ripDpiScreenBackground(),
        title = stringResource(R.string.title_dns_settings),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = unsavedChangesBack(dirty, onBack),
        contentWidth = RipDpiScaffoldWidth.Form,
    ) {
        noticeBanner(scrollState)
        DnsModeWarnings(uiState = uiState, onSendDnsThroughRelay = extras.onSendDnsThroughRelay)
        DnsActiveConfigurationCard(uiState = uiState, selectedResolver = selectedResolver)
        if (!uiState.isVpn) extras.localNetworkDns()
        DnsModeSection(uiState = uiState, onModeSelected = onModeSelected)
        DnsResolverCatalogSection(uiState = editorUiState, onResolverSelected = onResolverSelected)
        DnsCustomResolverSettingsSection(
            uiState = editorUiState,
            persistedProtocol = uiState.dns.encryptedDnsProtocol,
            input = input,
            validation = validation,
            onSaveCustomDoh = onSaveCustomDoh,
            onSaveCustomDot = onSaveCustomDot,
            onSaveCustomDnsCrypt = onSaveCustomDnsCrypt,
            onSaveCustomOdoh = onSaveCustomOdoh,
            onSavePlainDns = onSavePlainDns,
        )
        // The transport choice and IPv6 rarely change; a saved non-DoH protocol opens the section.
        AdvancedSection(
            initiallyExpanded =
                uiState.dns.encryptedDnsProtocol != EncryptedDnsProtocolDoh || uiState.dns.tlsRootsPem.isNotBlank(),
            testTag = RipDpiTestTags.DnsAdvanced,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.lg)) {
                DnsProtocolSection(
                    uiState = editorUiState,
                    onProtocolSelected = { protocol ->
                        if (protocol == EncryptedDnsProtocolDoh) {
                            draftProtocol = null
                            onProtocolSelected(protocol)
                        } else {
                            draftProtocol = protocol
                        }
                    },
                )
                if (showsTlsRoots) {
                    DnsTlsRootsSection(field = tlsRoots, onSave = extras.onSaveTlsRoots)
                }
                DnsIpv6Section(ipv6Enable = uiState.ipv6Enable, onIpv6Changed = onIpv6Changed)
            }
        }
    }
}

@Composable
private fun DnsModeWarnings(
    uiState: SettingsUiState,
    onSendDnsThroughRelay: () -> Unit,
) {
    if (!uiState.isVpn) {
        WarningBanner(
            title = stringResource(R.string.dns_proxy_banner_title),
            message = stringResource(R.string.dns_proxy_banner_body),
            tone = WarningBannerTone.Restricted,
        )
    } else if (uiState.dns.bypassesRelay) {
        WarningBanner(
            title = stringResource(R.string.dns_relay_bypass_title),
            message = stringResource(R.string.dns_relay_bypass_body),
            testTag = RipDpiTestTags.DnsRelayBypass,
            onClick = onSendDnsThroughRelay,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun DnsSettingsEncryptedPreview() {
    RipDpiTheme {
        DnsSettingsScreen(
            uiState =
                SettingsUiState(
                    ripdpiMode = Mode.VPN.preferenceValue,
                    dns =
                        DnsUiState(
                            dnsMode = DnsModeEncrypted,
                            dnsProviderId = DnsProviderCloudflare,
                            encryptedDnsProtocol = EncryptedDnsProtocolDoh,
                            encryptedDnsHost = "cloudflare-dns.com",
                            encryptedDnsPort = 443,
                            encryptedDnsTlsServerName = "cloudflare-dns.com",
                            encryptedDnsBootstrapIps = listOf("1.1.1.1", "1.0.0.1").toImmutableList(),
                            encryptedDnsDohUrl = "https://cloudflare-dns.com/dns-query",
                        ),
                    isVpn = true,
                ),
            onBack = {},
            onModeSelected = {},
            onProtocolSelected = {},
            onResolverSelected = {},
            onSaveCustomDoh = { _, _ -> },
            onSaveCustomDot = { _, _, _, _, _ -> },
            onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
            onSaveCustomOdoh = { _, _ -> },
            onSavePlainDns = {},
            onIpv6Changed = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun DnsSettingsPlainPreview() {
    RipDpiTheme {
        DnsSettingsScreen(
            uiState =
                SettingsUiState(
                    ripdpiMode = Mode.VPN.preferenceValue,
                    dns =
                        DnsUiState(
                            dnsMode = DnsModePlainUdp,
                            dnsProviderId = DnsProviderCustom,
                            dnsIp = "9.9.9.9",
                        ),
                    isVpn = true,
                ),
            onBack = {},
            onModeSelected = {},
            onProtocolSelected = {},
            onResolverSelected = {},
            onSaveCustomDoh = { _, _ -> },
            onSaveCustomDot = { _, _, _, _, _ -> },
            onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
            onSaveCustomOdoh = { _, _ -> },
            onSavePlainDns = {},
            onIpv6Changed = {},
        )
    }
}
