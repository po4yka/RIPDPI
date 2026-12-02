package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.core.runtime.probe.StrategyCompatibilityNativeBindings
import com.poyka.ripdpi.data.strategy.effectiveTcpChainSteps
import com.poyka.ripdpi.data.strategy.effectiveUdpChainSteps
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.serialization.RipDpiJson
import com.poyka.ripdpi.service.packetbackend.requestsPacketHelper
import com.poyka.ripdpi.utility.firstShellArgument
import com.poyka.ripdpi.utility.shellSplit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

enum class StrategyCompatibilityMode(
    internal val wire: String,
) {
    Proxy("proxy"),
    Vpn("vpn"),
    ProxyRoot("proxyRoot"),
    VpnRoot("vpnRoot"),
    ;

    companion object {
        fun from(
            serviceMode: String,
            packetAccess: Boolean,
        ): StrategyCompatibilityMode =
            when {
                serviceMode.equals("proxy", ignoreCase = true) -> if (packetAccess) ProxyRoot else Proxy
                packetAccess -> VpnRoot
                else -> Vpn
            }
    }
}

fun selectedStrategyCompatibilityMode(
    settings: AppSettings,
    packetAccess: Boolean,
    nfqws: Boolean,
): StrategyCompatibilityMode {
    val request =
        packetAccess && (
            nfqws || (
                !settings.enableCmdSettings &&
                    requestsPacketHelper(settings.effectiveTcpChainSteps(), settings.effectiveUdpChainSteps())
            )
        )
    return StrategyCompatibilityMode.from(settings.ripdpiMode, request)
}

enum class StrategyCompatibilityStatus { Supported, Different, RequiresMode, Unverified, Unsupported }

enum class StrategyCompatibilityIssue { Invalid, Unavailable, TooLarge, ConflictingProfiles, CommandLineEditor }

enum class StrategyCompatibilityReason(
    val status: StrategyCompatibilityStatus,
) {
    Payload(StrategyCompatibilityStatus.Supported),
    OrderedBytes(StrategyCompatibilityStatus.Different),
    PacketRequired(StrategyCompatibilityStatus.RequiresMode),
    PacketConditional(StrategyCompatibilityStatus.Different),
    CustomLua(StrategyCompatibilityStatus.Unverified),
    UnknownStep(StrategyCompatibilityStatus.Unverified),
    SocketConditional(StrategyCompatibilityStatus.Different),
    NativeStep(StrategyCompatibilityStatus.Supported),
    InvalidParameters(StrategyCompatibilityStatus.Unsupported),
    DisabledStep(StrategyCompatibilityStatus.Different),
    NoExecutor(StrategyCompatibilityStatus.Unsupported),
    YamlRequired(StrategyCompatibilityStatus.Unsupported),
    RuleUnavailable(StrategyCompatibilityStatus.Unsupported),
    ProfileUnavailable(StrategyCompatibilityStatus.Unsupported),
    NfqwsNeedsHelper(StrategyCompatibilityStatus.RequiresMode),
    NfqwsConditional(StrategyCompatibilityStatus.Unverified),
    NfqwsRestricted(StrategyCompatibilityStatus.Unsupported),
}

data class StrategyCompatibilityRow(
    val strategy: String,
    val step: Int,
    val name: String,
    val reason: StrategyCompatibilityReason,
)

data class StrategyCompatibilityReport(
    val rows: List<StrategyCompatibilityRow> = emptyList(),
    val issue: StrategyCompatibilityIssue? = null,
    val externalHosts: Boolean = false,
)

@Serializable
private data class NativeReport(
    val rows: List<NativeRow>,
    val externalHosts: Boolean = false,
)

@Serializable
private data class NativeRow(
    val strategy: String,
    val step: Int,
    val name: String,
    val reason: String,
)

private const val MaxImportedStrategyBytes = 64 * 1024

fun isNfqwsProfile(text: String): Boolean = firstShellArgument(text.take(MaxAnalyzedCommandChars)) == "nfqws2"

suspend fun strategyCompatibilityReport(
    text: String,
    mode: StrategyCompatibilityMode,
    commandLine: Boolean = false,
    conflictingProfiles: Boolean = false,
): StrategyCompatibilityReport? =
    withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext null
        val nfqws = isNfqwsProfile(text)
        if (commandLine && !nfqws) return@withContext null
        val report =
            when {
                text.length > MaxAnalyzedCommandChars -> {
                    StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.TooLarge)
                }

                nfqws -> {
                    inspectNfqwsArguments(shellSplit(text).drop(1), mode)
                }

                text.toByteArray().size > MaxImportedStrategyBytes -> {
                    StrategyCompatibilityReport(
                        issue = StrategyCompatibilityIssue.TooLarge,
                    )
                }

                else -> {
                    inspectStrategy(text, mode)
                }
            }
        when {
            report.issue != null -> report
            conflictingProfiles -> report.copy(issue = StrategyCompatibilityIssue.ConflictingProfiles)
            nfqws && !commandLine -> report.copy(issue = StrategyCompatibilityIssue.CommandLineEditor)
            else -> report
        }
    }

private fun inspectStrategy(
    text: String,
    mode: StrategyCompatibilityMode,
): StrategyCompatibilityReport =
    try {
        val json = StrategyCompatibilityNativeBindings.inspect(text, mode.wire)
        if (json == null) {
            StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.Invalid)
        } else {
            val native = RipDpiJson.decodeFromString<NativeReport>(json)
            val rows =
                native.rows.map { row ->
                    val reason =
                        StrategyCompatibilityReason.entries.firstOrNull {
                            it.name.equals(
                                row.reason,
                                ignoreCase = true,
                            )
                        }
                    StrategyCompatibilityRow(
                        row.strategy,
                        row.step,
                        row.name,
                        reason ?: StrategyCompatibilityReason.UnknownStep,
                    )
                }
            StrategyCompatibilityReport(rows, externalHosts = native.externalHosts)
        }
    } catch (_: LinkageError) {
        StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.Unavailable)
    } catch (_: RuntimeException) {
        StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.Unavailable)
    }
