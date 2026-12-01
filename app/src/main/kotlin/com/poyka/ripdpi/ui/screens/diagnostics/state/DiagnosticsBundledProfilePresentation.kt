package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.evidence.transfer.EchTransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadProfileId
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.platform.StringResolver

internal fun DiagnosticProfile.localizedBundledName(strings: StringResolver): String =
    if (source == "bundled") localizedBundledProfileName(id, name, strings) else name

/** Localizes a stored bundled-profile name; a renamed profile or unknown id keeps its stored name. */
internal fun localizedBundledProfileName(
    id: String,
    name: String,
    strings: StringResolver,
): String {
    val bundled = bundledProfileTitles[id]
    return if (bundled != null && name == bundled.first) strings.getString(bundled.second) else name
}

internal fun BypassApproachSummary.localizedDisplayName(strings: StringResolver): String =
    if (approachId.kind == BypassApproachKind.Profile) {
        localizedBundledProfileName(approachId.value, displayName, strings)
    } else {
        displayName
    }

/** The bundled quick strategy test: the profile that "Run strategy test" on the Connection screen starts. */
internal const val AutomaticProbingProfileId = "automatic-probing"

private val bundledProfileTitles =
    mapOf(
        "default" to ("Default diagnostics" to R.string.diagnostics_profile_connectivity_title),
        "resolver-audit" to ("Resolver audit" to R.string.diagnostics_profile_resolver_audit_title),
        "selective-availability-matrix" to ("Selective availability matrix" to R.string.diagnostics_matrix_title),
        VerifiedDownloadProfileId to ("Verified HTTPS download" to R.string.diagnostics_verified_download_title),
        VerifiedUploadProfileId to ("Verified HTTPS upload" to R.string.diagnostics_verified_upload_title),
        EchTransferComparisonProfileId to ("ECH transfer comparison" to R.string.diagnostics_ech_transfer_title),
        Http3TransferComparisonProfileId to
            ("HTTPS/TCP and HTTP/3 comparison" to R.string.diagnostics_http3_transfer_title),
        TransferVolumeComparisonProfileId to
            ("Short and long HTTPS downloads" to R.string.diagnostics_volume_transfer_title),
        "ip-family-connectivity" to ("IPv4, IPv6 and NAT64 connectivity" to R.string.diagnostics_ip_title),
        "http3-connectivity" to ("HTTP/3 connectivity" to R.string.diagnostics_http3_title),
        "http3-connectivity-cloudflare" to
            ("HTTP/3 connectivity (Cloudflare)" to R.string.diagnostics_http3_cloudflare_title),
        "pmtu-connectivity" to ("Active packet sizes / PMTU" to R.string.diagnostics_pmtu_title),
        "pmtu-connectivity-cloudflare" to
            ("Active packet sizes / PMTU (Cloudflare)" to R.string.diagnostics_pmtu_cloudflare_title),
        "tls-hop-comparison" to ("TLS hop comparison" to R.string.diagnostics_tls_hop_title),
        "quic-version-matrix" to ("QUIC version matrix" to R.string.diagnostics_quic_version_title),
        AutomaticProbingProfileId to ("Automatic probing" to R.string.diagnostics_scan_automatic_probing),
        "automatic-audit" to ("Automatic audit" to R.string.diagnostics_scan_automatic_audit),
        "dpi-detector-full" to ("DPI Detector Full" to R.string.diagnostics_profile_dpi_detector_full_title),
        "ru-web-connectivity" to ("Russia Web Connectivity" to R.string.diagnostics_profile_ru_web_connectivity_title),
        "ru-messaging" to ("Russia Messaging Services" to R.string.diagnostics_profile_ru_messaging_title),
        "ru-circumvention" to
            ("Russia Sensitive Services Reachability" to R.string.diagnostics_profile_ru_circumvention_title),
        "ru-throttling" to ("Russia Throttling Check" to R.string.diagnostics_profile_ru_throttling_title),
        "path-comparison" to ("VPN vs direct path" to R.string.diagnostics_profile_path_comparison_title),
        "ru-dpi-full" to ("Russia DPI Full" to R.string.diagnostics_profile_ru_dpi_full_title),
        "ru-dpi-strategy" to ("Russia DPI Strategy Probe" to R.string.diagnostics_profile_ru_dpi_strategy_title),
    )
