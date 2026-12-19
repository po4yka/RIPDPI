package com.poyka.ripdpi.diagnostics.evidence.redaction

import com.poyka.ripdpi.diagnostics.evidence.path.canonicalHttp3ProbeEvidence
import com.poyka.ripdpi.diagnostics.evidence.path.canonicalIpFamilyProbeEvidence
import com.poyka.ripdpi.diagnostics.evidence.path.canonicalPmtuProbeEvidence
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.network.canonicalDnsResponseSemantics
import com.poyka.ripdpi.diagnostics.model.observedPrivateDnsMode
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionEvidenceKey
import com.poyka.ripdpi.diagnostics.model.probe.canonicalQuicVersionMatrixEvidence
import com.poyka.ripdpi.diagnostics.model.probe.canonicalTransferEvidence
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopEvidenceKey
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsMatrixEvidenceKey
import com.poyka.ripdpi.diagnostics.model.probe.tls.canonicalTlsHopComparisonEvidence
import com.poyka.ripdpi.diagnostics.model.probe.tls.canonicalTlsMatrixEvidence

internal fun NetworkSnapshotModel.redactPrivateDnsMode(): String =
    when (val mode = observedPrivateDnsMode.lowercase()) {
        "off", "none", "opportunistic", "strict", "unknown" -> mode
        else -> "strict"
    }

internal const val UndecodableArchivePayloadMarker = "{\"redactionStatus\":\"payload_decode_failed\"}"

internal fun redactDiagnosticsFreeText(value: String): String =
    value
        .replaceWhenContainsAny(PemBlockRegex, "<pem-redacted>", "-----BEGIN")
        .replaceWhenContainsAny(PemTailRegex, "$1<pem-redacted>", "-----END")
        .replaceWhenContainsAny(AuthorizationHeaderRegex, "$1 redacted", "authorization:")
        .replaceWhenContainsAny(CredentialUrlRegex, "$1//redacted@", "://")
        .replaceWhenContainsAny(SensitiveQueryRegex, "$1=redacted", "=")
        .replaceWhenContainsAny(BssidRegex, "redacted-bssid", ":")
        .replaceWhenContainsAny(QuotedNetworkNameRegex, "$1=\"redacted\"", "ssid=", "operator=", "carrier=")
        .replaceWhenContainsAny(UnquotedNetworkNameRegex, "$1=redacted", "ssid", "operator", "carrier")
        .replace(RustIpv4AddrRegex, "<ip-redacted>")
        .replace(Ipv4Regex, "<ip-redacted>")
        .replace(Ipv6Regex, "<ip-redacted>")

internal fun redactDiagnosticsLogcat(value: String): String =
    redactDiagnosticsFreeText(value)
        .replace(RawWireLogArrayRegex, "$1<raw-wire-redacted>")
        .replace(RawWireLogEncodedValueRegex, "$1<raw-wire-redacted>")
        .let(::redactEncodedHostCarriers)
        .replaceWhenContainsAny(UrlRegex, "<url-redacted>", "http://", "https://")
        .let(DiagnosticsArchivePathRedactor::redact)
        .replace(DnsNameRegex, "<host-redacted>")
        .replaceWhenContainsAny(
            EndpointFieldRegex,
            "$1=<redacted>",
            "host=",
            "hostname=",
            "target=",
            "server=",
            "resolverEndpoint=",
            "endpoint=",
            "addr=",
            "address=",
        )

internal fun redactDiagnosticsArchiveText(value: String): String =
    redactDiagnosticsLogcat(value)
        .replaceWhenContainsAny(
            JsonTargetArrayRegex,
            "$1[\"<redacted>\"]",
            "\"affectedTargets\"",
            "\"domainHosts\"",
            "\"quicHosts\"",
        ).replaceWhenContainsAny(
            JsonEndpointFieldRegex,
            "$1<redacted>\"",
            "\"address\"",
            "\"addr\"",
            "\"bssid\"",
            "\"dhcpServer\"",
            "\"endpoint\"",
            "\"gateway\"",
            "\"host\"",
            "\"hostname\"",
            "\"ipAddress\"",
            "\"listenerAddress\"",
            "\"proxyEndpoint\"",
            "\"resolverEndpoint\"",
            "\"server\"",
            "\"ssid\"",
            "\"subnetMask\"",
            "\"target\"",
            "\"upstreamAddress\"",
        )

private fun String.replaceWhenContainsAny(
    regex: Regex,
    replacement: String,
    vararg needles: String,
): String =
    if (needles.any { needle -> contains(needle, ignoreCase = true) }) {
        replace(regex, replacement)
    } else {
        this
    }

private val AuthorizationHeaderRegex = Regex("(?i)\\b(Proxy-Authorization:|Authorization:)\\s*(?:Basic|Bearer)\\s+\\S+")

private val PemBlockRegex =
    Regex(
        "-----BEGIN [^-\\r\\n]+-----.*?(?:-----END [^-\\r\\n]+-----|\\z)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

private const val PemFullBase64LinePattern = "[A-Za-z0-9+/]{8,}={0,2}"

private const val PemShortBase64FragmentPattern = "[A-Za-z0-9+/]{1,7}={0,2}"

private const val SensitivePemEndLabelPattern =
    "[A-Z0-9 ]*(?:CERTIFICATE(?: REQUEST)?|PRIVATE KEY|PUBLIC KEY)[A-Z0-9 ]*"

private const val AndroidLogcatLinePrefixPattern =
    "(?:\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\s+" +
        "(?:(?:\\d+\\s+){2}[VDIWEF]\\s+[^:\\r\\n]+|[VDIWEF]/[^:\\r\\n]+):\\s*|" +
        "[VDIWEF]/[^()\\r\\n]+\\(\\s*\\d+\\):\\s*)"

private val PemTailRegex =
    Regex(
        "(?m)(^|\\r?\\n)(?:(?:" +
            "(?:$AndroidLogcatLinePrefixPattern)?$PemShortBase64FragmentPattern[ \\t]*\\r?\\n" +
            "(?:(?:$AndroidLogcatLinePrefixPattern)?$PemFullBase64LinePattern[ \\t]*\\r?\\n)*" +
            "(?:(?:$AndroidLogcatLinePrefixPattern)?$PemShortBase64FragmentPattern[ \\t]*\\r?\\n)?|" +
            "(?:(?:$AndroidLogcatLinePrefixPattern)?$PemFullBase64LinePattern[ \\t]*\\r?\\n)+" +
            "(?:(?:$AndroidLogcatLinePrefixPattern)?$PemShortBase64FragmentPattern[ \\t]*\\r?\\n)?" +
            ")" +
            "(?:$AndroidLogcatLinePrefixPattern)?-----END $SensitivePemEndLabelPattern-----)",
        RegexOption.IGNORE_CASE,
    )

private val CredentialUrlRegex = Regex("([a-z][a-z0-9+.-]*:)//[^\\s/@:]+:[^\\s/@]+@", RegexOption.IGNORE_CASE)

private val SensitiveQueryRegex =
    Regex(
        "(?i)(?<![A-Za-z0-9_.-])" +
            "([A-Za-z0-9_.-]*?(?:token|auth|password|passwd|secret|key|psk|pbk|uuid)|sid)=([^\\s&]+)",
    )

private val BssidRegex = Regex("\\b[0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5}\\b")

private val QuotedNetworkNameRegex = Regex("(?i)\\b(ssid|operator|carrier)=([\"']).*?\\2")

private val UnquotedNetworkNameRegex = Regex("(?im)\\b(ssid|operator|carrier)\\s*=\\s*[^,;\\r\\n]+")

private val UrlRegex = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

private const val Ipv4OctetPattern = "(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)"

private val RustIpv4AddrRegex =
    Regex("(?i)\\bIpv4Addr\\(\\[\\s*$Ipv4OctetPattern(?:\\s*,\\s*$Ipv4OctetPattern){3}\\s*\\]\\)")

private val Ipv4Regex =
    Regex("(?<![A-Za-z0-9])$Ipv4OctetPattern(?:\\.$Ipv4OctetPattern){3}(?![A-Za-z0-9])")

private val Ipv6Regex =
    Regex(
        "(?i)(?<![A-Za-z0-9_])(?<!::)(?<!(?<![A-Za-z0-9_])[0-9a-f]{1,4}:)(?:" +
            "(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}(?::[0-9]{1,5})?|" +
            "(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})?::" +
            "(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})?" +
            ")(?![A-Za-z0-9_])(?!:[0-9a-f])(?!::)",
    )

private val DnsNameRegex =
    Regex(
        "(?iu)(?<![\\p{L}\\p{N}_-])" +
            "(?:[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?[.\\u3002\\uFF0E\\uFF61])+" +
            "(?:xn--[a-z0-9-]{2,59}|[\\p{L}]{2,63})(?![\\p{L}\\p{N}_-])",
    )

private val StackFrameLineRegex = Regex("^\\s*at [\\w.$<>/-]+\\(")

private val DnsLabelSeparatorRegex = Regex("[.\\u3002\\uFF0E\\uFF61]")

internal fun redactDiagnosticsStacktraceHosts(value: String): String =
    value.split('\n').joinToString("\n") { line ->
        if (StackFrameLineRegex.containsMatchIn(line)) {
            line
        } else {
            line.replace(DnsNameRegex) { match ->
                val lastLabel = match.value.split(DnsLabelSeparatorRegex).last()
                val jvmClassName = lastLabel.first().isUpperCase() && lastLabel.any(Char::isLowerCase)
                if (jvmClassName) match.value else "<host-redacted>"
            }
        }
    }

internal fun containsDiagnosticsDnsName(value: CharSequence): Boolean = DnsNameRegex.containsMatchIn(value)

private val EndpointFieldRegex =
    Regex(
        "(?i)\\b(host|hostname|target|server|resolverEndpoint|endpoint|addr|address)=" +
            "([^\\s,;\"\\\\\\]}]+)",
    )

private val RawWireLogArrayRegex =
    Regex("(?i)(\\bbytes\\s+(?:long|short(?:ed)?)\\s+version\\s*:\\s*)\\[[^\\r\\n]*]")

private val RawWireLogEncodedValueRegex =
    Regex(
        "(?i)(\\b(?:raw(?:packet|payload|bytes)?|packet|payload|wire)" +
            "(?:bytes|data|hex|base64|b64)?\\s*[:=]\\s*)[^\\s,;]+",
    )

private val JsonEndpointFieldRegex =
    Regex(
        JsonEndpointFieldKeyPattern +
            JsonEndpointFieldValuePattern,
        RegexOption.IGNORE_CASE,
    )

private val JsonTargetArrayRegex =
    Regex(
        "(\"(?:affectedTargets|domainHosts|quicHosts)\"\\s*:\\s*)\\[[^]]*]",
    )

private const val JsonEndpointFieldKeyPattern =
    "(\"(?:address|addr|bssid|dhcpServer|endpoint|gateway|host|hostname|ipAddress|" +
        "listenerAddress|proxyEndpoint|resolverEndpoint|server|ssid|subnetMask|target|" +
        "upstreamAddress)\"\\s*:\\s*\")"

private const val JsonEndpointFieldValuePattern =
    "(?!redacted|<redacted>|unavailable|unknown|none|null)(?:[^\"\\\\]|\\\\.)*\""

internal val DnsSemanticsObservationFields = setOf("udpResponse", "encryptedResponse")

private val DnsSemanticsDetailFields = setOf("udpDnsResponse", "encryptedDnsResponse")

internal val ArchiveCanonicalEvidence: Map<String, (String?) -> String?> =
    mapOf(
        QuicVersionEvidenceKey to ::canonicalQuicVersionMatrixEvidence,
        TlsHopEvidenceKey to ::canonicalTlsHopComparisonEvidence,
        TlsMatrixEvidenceKey to ::canonicalTlsMatrixEvidence,
        "pmtuEvidence" to ::canonicalPmtuProbeEvidence,
        "http3Evidence" to ::canonicalHttp3ProbeEvidence,
        "ipFamilyEvidence" to ::canonicalIpFamilyProbeEvidence,
        "transferEvidence" to ::canonicalTransferEvidence,
    ) + DnsSemanticsDetailFields.associateWith { ::canonicalDnsResponseSemantics }
