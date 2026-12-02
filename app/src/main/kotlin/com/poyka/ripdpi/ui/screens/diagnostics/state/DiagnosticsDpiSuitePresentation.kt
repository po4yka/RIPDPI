package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.diagnostics.network.DiagnosticsTlsClientState
import com.poyka.ripdpi.diagnostics.dpi.QuicFingerprint
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeOutcome
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeResult
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeSample
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeStartFailure
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.BootstrapVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityVerdict
import com.poyka.ripdpi.diagnostics.dpi.ech.EchBindingAttempt
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrLookupAttempt
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrOutcome
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrSource
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTransferKind
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeKind
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbeResult
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteSkipReason
import com.poyka.ripdpi.diagnostics.dpi.suite.SuiteVerdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Verdict
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.userMessage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException

internal fun DpiSuiteProbeResult.toDpiSuiteProbeRowUiModel(
    stringResolver: StringResolver,
): DiagnosticsDpiSuiteProbeRowUiModel =
    DiagnosticsDpiSuiteProbeRowUiModel(
        kind = kind,
        label = kind.displayLabel(stringResolver),
        status = statusLabel(stringResolver),
        detail = detailLabel(stringResolver),
        tone = tone(),
        detailRows = detailRows(stringResolver),
    )

private fun DpiSuiteProbeResult.detailRows(
    stringResolver: StringResolver,
): ImmutableList<DiagnosticsDpiSuiteProbeDetailUiModel> =
    when (this) {
        is DpiSuiteProbeResult.DnsIntegrity -> {
            val doqRows =
                result.doqResults
                    .groupingBy { it.verdict }
                    .eachCount()
                    .map { (verdict, count) ->
                        DiagnosticsDpiSuiteProbeDetailUiModel(
                            label = verdict.displayLabel(stringResolver),
                            detail = count.toString(),
                            tone = verdict.tone(),
                        )
                    }
            val bootstrapRows =
                result.dohBootstrapResults.filter { it.verdict != BootstrapVerdict.OK }.map { bootstrap ->
                    val row = bootstrap.toUiModel(stringResolver)
                    DiagnosticsDpiSuiteProbeDetailUiModel("${row.hostname} · ${row.verdict}", row.detail, row.tone)
                }
            (result.blockpageDnsDetails(stringResolver) + doqRows + bootstrapRows).toPersistentList()
        }

        is DpiSuiteProbeResult.DomainReachability -> {
            (
                results.mapNotNull { it.tlsClientState }.toDiagnosticsTlsDetailRows(stringResolver) +
                    results.flatMap { it.pageDetails(stringResolver) }
            ).toPersistentList()
        }

        is DpiSuiteProbeResult.Tcp16 -> {
            (
                results.mapNotNull { it.tlsClientState }.toDiagnosticsTlsDetailRows(stringResolver) +
                    results.filter { it.verdict != Tcp16Verdict.OK }.map { it.toSuiteDetail(stringResolver) }
            ).toPersistentList()
        }

        is DpiSuiteProbeResult.AllowlistSni -> {
            results.values.map { it.toSuiteDetail(stringResolver) }.toPersistentList()
        }

        is DpiSuiteProbeResult.Telegram -> {
            (
                listOf(
                    result.download.toSuiteDetail(stringResolver, TelegramTransferKind.DOWNLOAD),
                    result.upload.toSuiteDetail(stringResolver, TelegramTransferKind.UPLOAD),
                ) + result.dcResults.map { it.toSuiteDetail(stringResolver) }
            ).toPersistentList()
        }

        is DpiSuiteProbeResult.QuicH3 -> {
            results.map { result -> result.toQuicDetailRow(stringResolver) }.toPersistentList()
        }

        is DpiSuiteProbeResult.EchReadiness -> {
            results
                .flatMap { result ->
                    listOf(result.toEchDetailRow(stringResolver)) +
                        result.bindingAttempts.map { it.toEchDetailRow(stringResolver) }
                }.toPersistentList()
        }

        else -> {
            persistentListOf()
        }
    }

private fun List<DiagnosticsTlsClientState>.toDiagnosticsTlsDetailRows(
    stringResolver: StringResolver,
): ImmutableList<DiagnosticsDpiSuiteProbeDetailUiModel> {
    val state = firstOrNull() ?: return persistentListOf()
    val mode =
        stringResolver.getString(
            when {
                state.nativeOwnedTlsAvailable -> R.string.diagnostics_tls_mode_native_owned
                state.fallbackActive -> R.string.diagnostics_tls_mode_android_fallback
                else -> R.string.diagnostics_tls_mode_default
            },
        )
    val tone =
        when {
            state.fallbackActive -> DiagnosticsTone.Warning
            state.nativeOwnedTlsAvailable -> DiagnosticsTone.Positive
            else -> DiagnosticsTone.Neutral
        }
    return buildList {
        state.profileId?.let { profile ->
            add(
                DiagnosticsDpiSuiteProbeDetailUiModel(
                    label = stringResolver.getString(R.string.diagnostics_tls_metric_profile),
                    detail = profile,
                    tone = DiagnosticsTone.Info,
                ),
            )
        }
        add(
            DiagnosticsDpiSuiteProbeDetailUiModel(
                label = stringResolver.getString(R.string.diagnostics_tls_metric_mode),
                detail = mode,
                tone = tone,
            ),
        )
    }.toPersistentList()
}

private fun QuicProbeResult.toQuicDetailRow(stringResolver: StringResolver): DiagnosticsDpiSuiteProbeDetailUiModel =
    DiagnosticsDpiSuiteProbeDetailUiModel(
        label = peerAddress?.takeUnless { it == target }?.let { "$target · $it" } ?: target,
        detail =
            startFailure?.label(stringResolver)
                ?: QuicFingerprint.entries.joinToString(" | ") { fingerprint ->
                    val samples = attempts[fingerprint].orEmpty()
                    val details =
                        samples.takeIf { it.isNotEmpty() }?.joinToString(" → ") { it.label(stringResolver) }
                            ?: stringResolver.getString(R.string.diagnostics_matrix_stage_not_run)
                    stringResolver.getString(fingerprint.detailFormat, details)
                },
        tone = verdict.tone(),
    )

private val QuicFingerprint.detailFormat: Int
    get() =
        when (this) {
            QuicFingerprint.CHROME_120 -> R.string.diagnostics_dpi_suite_quic_template_a_format
            QuicFingerprint.FIREFOX_121 -> R.string.diagnostics_dpi_suite_quic_template_b_format
            QuicFingerprint.GENERIC_V1 -> R.string.diagnostics_dpi_suite_generic_format
            QuicFingerprint.VN_PROBE -> R.string.diagnostics_dpi_suite_vn_format
        }

private fun QuicProbeStartFailure.label(stringResolver: StringResolver): String =
    stringResolver.getString(
        when (this) {
            QuicProbeStartFailure.DNS_TIMEOUT -> R.string.diagnostics_error_timeout
            QuicProbeStartFailure.DNS_ERROR -> R.string.diagnostics_error_dns_failure
        },
    )

private fun QuicProbeSample.label(stringResolver: StringResolver): String {
    val label =
        when (outcome) {
            QuicProbeOutcome.INITIAL_CRYPTO -> {
                "Initial + CRYPTO"
            }

            QuicProbeOutcome.INITIAL_ACK -> {
                "Initial + ACK"
            }

            QuicProbeOutcome.INITIAL_OTHER -> {
                "Initial"
            }

            QuicProbeOutcome.INITIAL_CLOSE -> {
                "CONNECTION_CLOSE"
            }

            QuicProbeOutcome.RETRY -> {
                "Retry"
            }

            QuicProbeOutcome.VERSION_NEGOTIATION -> {
                stringResolver.getString(R.string.diagnostics_stages_observed)
            }

            QuicProbeOutcome.NO_RESPONSE -> {
                stringResolver.getString(R.string.diagnostics_stages_timed_out)
            }

            QuicProbeOutcome.UNCORRELATED_RESPONSE -> {
                stringResolver.getString(R.string.diagnostics_dpi_suite_quic_unmatched)
            }

            QuicProbeOutcome.RECEIVE_LIMIT_REACHED -> {
                stringResolver.getString(R.string.diagnostics_dpi_suite_quic_receive_limit)
            }

            QuicProbeOutcome.TRANSPORT_ERROR -> {
                stringResolver.getString(R.string.diagnostics_error_connect_failure)
            }

            QuicProbeOutcome.VALIDATION_ERROR -> {
                stringResolver.getString(R.string.diagnostics_dpi_suite_quic_validation_error)
            }

            QuicProbeOutcome.PACKET_BUILD_ERROR -> {
                stringResolver.getString(R.string.diagnostics_error_start_failed)
            }

            QuicProbeOutcome.BUDGET_EXHAUSTED -> {
                stringResolver.getString(R.string.diagnostics_matrix_stage_not_run)
            }
        }
    return latencyMs?.let { "$label (${stringResolver.getString(R.string.diagnostics_transfer_ms, it)})" } ?: label
}

private fun QuicProbeVerdict.tone(): DiagnosticsTone =
    when (this) {
        QuicProbeVerdict.QUIC_OK -> DiagnosticsTone.Positive
        QuicProbeVerdict.QUIC_DEGRADED -> DiagnosticsTone.Warning
        QuicProbeVerdict.QUIC_INCONCLUSIVE -> DiagnosticsTone.Neutral
    }

private fun EchProbeResult.toEchDetailRow(stringResolver: StringResolver): DiagnosticsDpiSuiteProbeDetailUiModel =
    DiagnosticsDpiSuiteProbeDetailUiModel(
        label = target,
        detail =
            buildList {
                add(verdict.label(stringResolver))
                add(
                    stringResolver.getString(
                        R.string.diagnostics_dpi_suite_https_rr_format,
                        httpsRrFetched.yesNoLabel(stringResolver),
                    ),
                )
                addAll(httpsLookups.distinct().map { it.label(stringResolver) })
                if (hasMeasurement) {
                    add(
                        stringResolver.getString(
                            R.string.diagnostics_dpi_suite_negotiated_format,
                            negotiatedEch.yesNoLabel(stringResolver),
                        ),
                    )
                }
                add(latencyLabel(stringResolver))
            }.joinToString(" | "),
        tone = verdict.echTone(),
    )

private fun EchBindingAttempt.toEchDetailRow(strings: StringResolver): DiagnosticsDpiSuiteProbeDetailUiModel =
    DiagnosticsDpiSuiteProbeDetailUiModel(
        label = diagnosticPeerLabel(endpoint.host, endpoint.port),
        detail =
            buildList {
                add(
                    strings.getString(
                        R.string.diagnostics_dpi_suite_https_rr_format,
                        strings.getString(source.labelRes()),
                    ),
                )
                add(verdict.label(strings))
                peerAddress?.let(::add)
                latencyMs?.let { add(strings.getString(R.string.diagnostics_transfer_ms, it)) }
            }.joinToString(" | "),
        tone = verdict.echTone(),
    )

private fun EchProbeVerdict.label(strings: StringResolver): String =
    strings.getString(
        when (this) {
            EchProbeVerdict.ECH_OK -> {
                R.string.diagnostics_dpi_suite_ech_ok
            }

            EchProbeVerdict.ECH_REJECTED -> {
                R.string.diagnostics_dpi_suite_ech_rejected
            }

            EchProbeVerdict.ECH_NO_CONFIG -> {
                R.string.diagnostics_dpi_suite_no_ech_config
            }

            EchProbeVerdict.ECH_LOOKUP_INCONCLUSIVE, EchProbeVerdict.ECH_HANDSHAKE_INCONCLUSIVE -> {
                R.string.diagnostics_pmtu_inconclusive
            }

            EchProbeVerdict.ECH_UNSUPPORTED_ENDPOINT -> {
                R.string.diagnostics_dpi_suite_ech_endpoint_unsupported
            }

            EchProbeVerdict.ECH_UNUSABLE_CONFIG -> {
                R.string.diagnostics_dpi_suite_ech_config_unusable
            }

            EchProbeVerdict.ECH_TIMEOUT -> {
                R.string.diagnostics_ip_timeout
            }

            EchProbeVerdict.ECH_TRANSPORT_ERROR -> {
                R.string.diagnostics_dns_transport_error
            }

            EchProbeVerdict.ECH_TLS_ERROR -> {
                R.string.diagnostics_replay_error_tls_handshake_failed
            }

            EchProbeVerdict.ECH_CERTIFICATE_ERROR -> {
                R.string.diagnostics_dpi_suite_ech_certificate_failure
            }

            EchProbeVerdict.ECH_BRIDGE_UNAVAILABLE -> {
                R.string.diagnostics_ip_unsupported
            }
        },
    )

private fun HttpsRrSource.labelRes(): Int =
    when (this) {
        HttpsRrSource.DOH -> R.string.diagnostics_dns_source_doh_wire
        HttpsRrSource.SYSTEM -> R.string.diagnostics_stages_lane_dns_system
    }

private fun HttpsRrLookupAttempt.label(stringResolver: StringResolver): String {
    val sourceLabel = source.labelRes()
    val outcomeLabel =
        when (outcome) {
            HttpsRrOutcome.ANSWER -> R.string.diagnostics_cidr_whitelist_status_ok

            HttpsRrOutcome.NODATA -> R.string.diagnostics_dns_nodata

            HttpsRrOutcome.NXDOMAIN -> R.string.diagnostics_dns_nxdomain

            HttpsRrOutcome.DNS_ERROR -> R.string.diagnostics_dns_other_rcode

            HttpsRrOutcome.TRUNCATED -> R.string.diagnostics_dns_truncated

            HttpsRrOutcome.MALFORMED -> R.string.diagnostics_dns_malformed

            HttpsRrOutcome.TIMEOUT -> R.string.diagnostics_dns_timeout

            HttpsRrOutcome.TRANSPORT_ERROR, HttpsRrOutcome.HTTP_ERROR -> R.string.diagnostics_dns_transport_error

            HttpsRrOutcome.PLATFORM_UNSUPPORTED -> R.string.diagnostics_ip_unsupported

            HttpsRrOutcome.NOT_OBSERVED,
            HttpsRrOutcome.ALIAS_LIMIT,
            HttpsRrOutcome.SERVICE_UNAVAILABLE,
            -> R.string.diagnostics_dns_missing
        }
    val detail =
        when (outcome) {
            HttpsRrOutcome.HTTP_ERROR -> " (HTTP $httpStatus)"
            HttpsRrOutcome.DNS_ERROR -> " (RCODE $rcode)"
            else -> ""
        }
    return "${stringResolver.getString(sourceLabel)}: ${stringResolver.getString(outcomeLabel)}$detail"
}

private fun Boolean.yesNoLabel(stringResolver: StringResolver): String =
    if (this) {
        stringResolver.getString(
            R.string.diagnostics_dpi_suite_yes,
        )
    } else {
        stringResolver.getString(R.string.diagnostics_dpi_suite_no)
    }

private fun EchProbeResult.latencyLabel(stringResolver: StringResolver): String =
    tlsLatencyMs
        ?.let { latency -> stringResolver.getString(R.string.diagnostics_transfer_ms, latency) }
        ?: stringResolver.getString(R.string.diagnostics_dpi_suite_no_latency)

private fun EchProbeVerdict.echTone(): DiagnosticsTone =
    when (this) {
        EchProbeVerdict.ECH_OK -> DiagnosticsTone.Positive

        EchProbeVerdict.ECH_NO_CONFIG,
        EchProbeVerdict.ECH_LOOKUP_INCONCLUSIVE,
        EchProbeVerdict.ECH_HANDSHAKE_INCONCLUSIVE,
        EchProbeVerdict.ECH_BRIDGE_UNAVAILABLE,
        EchProbeVerdict.ECH_UNSUPPORTED_ENDPOINT,
        EchProbeVerdict.ECH_UNUSABLE_CONFIG,
        -> DiagnosticsTone.Neutral

        EchProbeVerdict.ECH_REJECTED,
        EchProbeVerdict.ECH_TIMEOUT,
        EchProbeVerdict.ECH_TRANSPORT_ERROR,
        EchProbeVerdict.ECH_TLS_ERROR,
        EchProbeVerdict.ECH_CERTIFICATE_ERROR,
        -> DiagnosticsTone.Warning
    }

private fun DpiSuiteProbeResult.statusLabel(stringResolver: StringResolver): String {
    val resource =
        when (this) {
            is DpiSuiteProbeResult.DnsIntegrity -> {
                statusResource()
            }

            is DpiSuiteProbeResult.DnsAvailability -> {
                if (results.all { server -> server.availableDomains > 0 }) {
                    R.string.diagnostics_cidr_whitelist_status_ok
                } else {
                    R.string.diagnostics_dpi_suite_partial
                }
            }

            is DpiSuiteProbeResult.DomainReachability -> {
                flaggedStatusResource(
                    results.any { domain -> domain.verdict != DomainVerdict.OK },
                )
            }

            is DpiSuiteProbeResult.Tcp16 -> {
                statusResource()
            }

            is DpiSuiteProbeResult.AllowlistSni -> {
                statusResource()
            }

            is DpiSuiteProbeResult.Telegram -> {
                when (result.verdict) {
                    TelegramTestVerdict.OK -> R.string.diagnostics_cidr_whitelist_status_ok
                    TelegramTestVerdict.PARTIAL -> R.string.diagnostics_dpi_suite_partial
                    TelegramTestVerdict.ERROR -> R.string.diagnostics_dpi_suite_error
                }
            }

            is DpiSuiteProbeResult.QuicH3 -> {
                when (quicTone()) {
                    DiagnosticsTone.Positive -> R.string.diagnostics_cidr_whitelist_status_ok
                    DiagnosticsTone.Warning -> R.string.diagnostics_dpi_suite_partial
                    else -> R.string.diagnostics_dpi_suite_quic_inconclusive
                }
            }

            is DpiSuiteProbeResult.EchReadiness -> {
                statusResource()
            }

            is DpiSuiteProbeResult.Skipped -> {
                R.string.diagnostics_dpi_suite_skipped
            }

            is DpiSuiteProbeResult.Failed -> {
                R.string.status_connection_stage_state_failed
            }
        }
    return stringResolver.getString(resource)
}

private fun DpiSuiteProbeResult.Tcp16.statusResource(): Int =
    when {
        results.none { it.verdict == Tcp16Verdict.OK } -> R.string.diagnostics_pmtu_inconclusive
        results.any { it.verdict != Tcp16Verdict.OK } -> R.string.diagnostics_dpi_suite_partial
        else -> R.string.diagnostics_cidr_whitelist_status_ok
    }

private fun DpiSuiteProbeResult.AllowlistSni.statusResource(): Int =
    when {
        results.isEmpty() || results.values.all { it.aborted && it.compatibleSnis.isEmpty() } -> {
            R.string.diagnostics_pmtu_inconclusive
        }

        results.values.any { it.aborted } -> {
            R.string.diagnostics_dpi_suite_partial
        }

        results.values.any { it.compatibleSnis.isNotEmpty() } -> {
            R.string.diagnostics_byoh_metric_compatible
        }

        else -> {
            R.string.asset_provider_version_none
        }
    }

private fun DpiSuiteProbeResult.DnsIntegrity.statusResource(): Int =
    when {
        result.bootstrapFlagged == 0 && !result.doqIncomplete && result.domains.isNotEmpty() &&
            result.domains.all { it.verdict == DnsIntegrityVerdict.DNS_OK } -> {
            R.string.diagnostics_cidr_whitelist_status_ok
        }

        result.bootstrapFlagged > 0 || result.doqFlagged > 0 ||
            result.domains.any {
                it.verdict == DnsIntegrityVerdict.DNS_DISAGREEMENT ||
                    it.verdict == DnsIntegrityVerdict.DNS_FAILURE_AGREEMENT ||
                    it.verdict == DnsIntegrityVerdict.FAKE_IP
            }
        -> {
            R.string.diagnostics_dns_integrity_metric_flagged
        }

        else -> {
            R.string.diagnostics_dpi_suite_partial
        }
    }

private fun DpiSuiteProbeResult.EchReadiness.statusResource(): Int =
    when {
        results.none { it.hasMeasurement } -> {
            R.string.diagnostics_pmtu_inconclusive
        }

        results.any { it.hasMeasurement && it.verdict != EchProbeVerdict.ECH_OK } -> {
            R.string.diagnostics_dns_integrity_metric_flagged
        }

        results.any { !it.hasMeasurement } -> {
            R.string.diagnostics_dpi_suite_partial
        }

        else -> {
            R.string.diagnostics_cidr_whitelist_status_ok
        }
    }

private fun flaggedStatusResource(flagged: Boolean): Int =
    if (flagged) R.string.diagnostics_dns_integrity_metric_flagged else R.string.diagnostics_cidr_whitelist_status_ok

private fun DpiSuiteProbeResult.detailLabel(stringResolver: StringResolver): String =
    when (this) {
        is DpiSuiteProbeResult.DnsIntegrity -> {
            val flagged = result.domains.count { domain -> domain.verdict != DnsIntegrityVerdict.DNS_OK }
            val dns =
                stringResolver.getString(
                    R.string.diagnostics_dpi_suite_dns_integrity_format,
                    flagged,
                    result.domains.size,
                    result.stubIps.size,
                )
            val doq = stringResolver.getString(R.string.diagnostics_dns_integrity_metric_doq_checks)
            "$dns · $doq ${result.doqCoverageLabel(stringResolver)}"
        }

        is DpiSuiteProbeResult.DnsAvailability -> {
            val available = results.count { server -> server.availableDomains > 0 }
            stringResolver.getString(R.string.diagnostics_dpi_suite_dns_availability_format, available, results.size)
        }

        is DpiSuiteProbeResult.DomainReachability -> {
            val ok = results.count { domain -> domain.verdict == DomainVerdict.OK }
            stringResolver.getString(R.string.diagnostics_dpi_suite_domains_format, ok, results.size)
        }

        is DpiSuiteProbeResult.Tcp16 -> {
            val complete = results.count { it.verdict == Tcp16Verdict.OK }
            stringResolver.getString(R.string.diagnostics_dpi_suite_tcp16_completed, complete, results.size)
        }

        is DpiSuiteProbeResult.AllowlistSni -> {
            val count = results.values.sumOf { it.compatibleSnis.size }
            stringResolver.getQuantityString(R.plurals.diagnostics_sni_complete, count, count, results.size)
        }

        is DpiSuiteProbeResult.Telegram -> {
            val reachable = result.dcResults.count { dc -> dc.reachable }
            stringResolver.getString(
                R.string.diagnostics_dpi_suite_telegram_format,
                stringResolver.getString(result.download.status.labelRes()),
                stringResolver.getString(result.upload.status.labelRes()),
                reachable,
                result.dcResults.size,
            )
        }

        is DpiSuiteProbeResult.QuicH3 -> {
            val ok = results.count { result -> result.verdict == QuicProbeVerdict.QUIC_OK }
            val summary =
                stringResolver.getString(
                    R.string.diagnostics_dpi_suite_quic_format,
                    ok,
                    results.size + skippedTargetCount,
                )
            if (skippedTargetCount > 0) {
                "$summary · ${stringResolver.getString(
                    R.string.diagnostics_dpi_suite_quic_not_measured,
                    skippedTargetCount,
                )}"
            } else {
                summary
            }
        }

        is DpiSuiteProbeResult.EchReadiness -> {
            val ok = results.count { result -> result.verdict == EchProbeVerdict.ECH_OK }
            stringResolver.getString(R.string.diagnostics_dpi_suite_ech_format, ok, results.size)
        }

        is DpiSuiteProbeResult.Skipped -> {
            stringResolver.getString(
                when (reason) {
                    DpiSuiteSkipReason.NO_VALID_TARGETS -> R.string.diagnostics_dpi_suite_no_valid_targets
                    DpiSuiteSkipReason.PREREQUISITE_NOT_SELECTED -> R.string.diagnostics_allowlist_sni_run_after_tcp16
                    DpiSuiteSkipReason.PREREQUISITE_UNAVAILABLE -> R.string.diagnostics_pmtu_inconclusive
                    DpiSuiteSkipReason.NOT_APPLICABLE -> R.string.diagnostics_stages_not_applicable
                },
            )
        }

        is DpiSuiteProbeResult.Failed -> {
            error
        }
    }

private fun DpiSuiteProbeResult.tone(): DiagnosticsTone =
    when (this) {
        is DpiSuiteProbeResult.Failed -> {
            DiagnosticsTone.Negative
        }

        is DpiSuiteProbeResult.Skipped -> {
            DiagnosticsTone.Neutral
        }

        is DpiSuiteProbeResult.DnsIntegrity -> {
            if (result.doqIncomplete || result.bootstrapFlagged > 0) {
                DiagnosticsTone.Warning
            } else {
                countTone(result.domains.count { domain -> domain.verdict != DnsIntegrityVerdict.DNS_OK })
            }
        }

        is DpiSuiteProbeResult.DnsAvailability -> {
            countTone(
                results.count { server -> server.availableDomains == 0 },
            )
        }

        is DpiSuiteProbeResult.DomainReachability -> {
            countTone(
                results.count { domain -> domain.verdict != DomainVerdict.OK },
            )
        }

        is DpiSuiteProbeResult.Tcp16 -> {
            when {
                results.isEmpty() || results.all { it.verdict == Tcp16Verdict.UNSUPPORTED } -> DiagnosticsTone.Neutral
                else -> countTone(results.count { it.verdict != Tcp16Verdict.OK })
            }
        }

        is DpiSuiteProbeResult.AllowlistSni -> {
            DiagnosticsTone.Neutral
        }

        is DpiSuiteProbeResult.Telegram -> {
            when (result.verdict) {
                TelegramTestVerdict.OK -> {
                    DiagnosticsTone.Positive
                }

                TelegramTestVerdict.PARTIAL -> {
                    DiagnosticsTone.Warning
                }

                TelegramTestVerdict.ERROR -> {
                    DiagnosticsTone.Negative
                }
            }
        }

        is DpiSuiteProbeResult.QuicH3 -> {
            quicTone()
        }

        is DpiSuiteProbeResult.EchReadiness -> {
            if (results.none { it.hasMeasurement }) {
                DiagnosticsTone.Neutral
            } else {
                countTone(results.count { it.verdict != EchProbeVerdict.ECH_OK })
            }
        }
    }

internal fun DpiProbeKind.displayLabel(stringResolver: StringResolver): String =
    when (this) {
        DpiProbeKind.DNS_INTEGRITY -> {
            stringResolver.getString(R.string.diagnostics_tool_dns_integrity_title)
        }

        DpiProbeKind.DNS_AVAILABILITY -> {
            stringResolver.getString(R.string.diagnostics_tool_dns_availability_title)
        }

        DpiProbeKind.DOMAIN_REACHABILITY -> {
            stringResolver.getString(
                R.string.diagnostics_tool_domain_reachability_title,
            )
        }

        DpiProbeKind.TCP16 -> {
            stringResolver.getString(R.string.diagnostics_dpi_probe_kind_tcp16)
        }

        DpiProbeKind.WHITELIST_SNI -> {
            stringResolver.getString(R.string.diagnostics_tool_sni_compatibility_title)
        }

        DpiProbeKind.TELEGRAM -> {
            stringResolver.getString(R.string.connection_health_destination_telegram)
        }

        DpiProbeKind.QUIC_H3 -> {
            stringResolver.getString(R.string.diagnostics_dpi_probe_kind_quic_h3)
        }

        DpiProbeKind.ECH_READINESS -> {
            stringResolver.getString(R.string.diagnostics_dpi_probe_kind_ech)
        }
    }

internal fun SuiteVerdict.summary(stringResolver: StringResolver): String =
    when (this) {
        SuiteVerdict.CLEAN -> {
            stringResolver.getString(
                R.string.diagnostics_dpi_suite_no_selected_dpi_probe_reported_warnings,
            )
        }

        SuiteVerdict.DPI_DETECTED -> {
            stringResolver.getString(
                R.string.diagnostics_dpi_suite_one_or_more_selected_probes_reported_dpi_like_interference,
            )
        }

        SuiteVerdict.DNS_INTERFERENCE -> {
            stringResolver.getString(
                R.string.diagnostics_dpi_suite_dns_integrity_probes_reported_resolver_path_interference,
            )
        }

        SuiteVerdict.MIXED -> {
            stringResolver.getString(
                R.string.diagnostics_dpi_suite_multiple_interference_categories_were_reported,
            )
        }

        SuiteVerdict.INCONCLUSIVE -> {
            stringResolver.getString(
                R.string.diagnostics_dpi_suite_too_many_selected_probes_failed_to_classify_the_path,
            )
        }
    }

private fun DpiSuiteProbeResult.QuicH3.quicTone(): DiagnosticsTone =
    when {
        results.none { it.verdict != QuicProbeVerdict.QUIC_INCONCLUSIVE } -> DiagnosticsTone.Neutral
        skippedTargetCount > 0 || results.any { it.verdict != QuicProbeVerdict.QUIC_OK } -> DiagnosticsTone.Warning
        else -> DiagnosticsTone.Positive
    }

private fun countTone(count: Int): DiagnosticsTone =
    if (count == 0) {
        DiagnosticsTone.Positive
    } else {
        DiagnosticsTone.Warning
    }

internal fun SuiteVerdict.label(stringResolver: StringResolver): String =
    stringResolver.getString(
        when (this) {
            SuiteVerdict.CLEAN -> R.string.diagnostics_dpi_suite_verdict_clean
            SuiteVerdict.DPI_DETECTED -> R.string.diagnostics_dpi_suite_verdict_dpi_detected
            SuiteVerdict.DNS_INTERFERENCE -> R.string.diagnostics_dpi_suite_verdict_dns_interference
            SuiteVerdict.MIXED -> R.string.diagnostics_dpi_suite_verdict_mixed
            SuiteVerdict.INCONCLUSIVE -> R.string.diagnostics_pmtu_inconclusive
        },
    )

internal fun DiagnosticsDpiSuiteToolUiModel.withFailure(
    error: Throwable,
    stringResolver: StringResolver,
): DiagnosticsDpiSuiteToolUiModel =
    if (error is CancellationException) {
        copy(
            state = DiagnosticsDpiSuiteState.Cancelled,
            summary = stringResolver.getString(R.string.diagnostics_dpi_suite_cancelled),
        )
    } else {
        copy(
            state = DiagnosticsDpiSuiteState.Failed,
            summary = stringResolver.getString(R.string.diagnostics_dpi_suite_failed_summary),
            errorMessage = stringResolver.userMessage(error),
        )
    }
