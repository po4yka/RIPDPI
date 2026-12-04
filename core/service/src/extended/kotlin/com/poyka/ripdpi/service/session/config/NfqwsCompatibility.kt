package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.service.packetbackend.MaxRootHelperFrameBytes
import com.poyka.ripdpi.service.packetbackend.MinRootHelperNonceLength
import com.poyka.ripdpi.service.packetbackend.StartNfqwsCommand
import com.poyka.ripdpi.service.packetbackend.nfqwsInitializers
import com.poyka.ripdpi.service.packetbackend.nfqwsStartParameters
import com.poyka.ripdpi.service.packetbackend.rootHelperRequestBytes

private val DisplayOption = Regex("--[a-z][a-z0-9-]{0,63}")
private val DisplayFunction = Regex("[A-Za-z_][A-Za-z0-9_]{0,95}")

internal fun editionCommandProfile(firstArgument: String): EditionCommandProfile? =
    NfqwsCommandProfile.takeIf { firstArgument == "nfqws2" }

private object NfqwsCommandProfile : EditionCommandProfile {
    override fun inspect(
        args: List<String>,
        mode: StrategyCompatibilityMode,
    ): StrategyCompatibilityReport = inspectNfqwsArguments(args, mode)

    override fun reachabilityWarning(args: List<String>): ProfileReachabilityWarning? =
        nfqwsProfileShadow(args)?.let { shadow ->
            ProfileReachabilityWarning(
                shadow.coveringProfile,
                (shadow.coveringProfile + 1..shadow.lastProfile).toList(),
                initialSelectionOnly = false,
            )
        }
}

private fun inspectNfqwsArguments(
    args: List<String>,
    mode: StrategyCompatibilityMode,
): StrategyCompatibilityReport =
    when {
        args.isEmpty() -> {
            StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.Invalid)
        }

        exceedsHelperLimits(args) -> {
            StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.TooLarge)
        }

        else -> {
            StrategyCompatibilityReport(args.mapIndexed { index, arg -> nfqwsRow(index + 1, arg, mode) })
        }
    }

private fun exceedsHelperLimits(args: List<String>): Boolean {
    if (args.size + nfqwsInitializers.size > MaxRootHelperStrategyArgs) return true
    val minimum = nfqwsStartParameters(args, directory = "/", pid = 1, protectPath = null)
    return rootHelperRequestBytes(StartNfqwsCommand, "0".repeat(MinRootHelperNonceLength), minimum).size >
        MaxRootHelperFrameBytes
}

private fun nfqwsRow(
    step: Int,
    arg: String,
    mode: StrategyCompatibilityMode,
): StrategyCompatibilityRow {
    val name = arg.substringBefore('=')
    val value = arg.substringAfter('=', "")
    val function = value.substringBefore(':').takeIf { name == "--lua-desync" && DisplayFunction.matches(it) }
    val ordinary = mode == StrategyCompatibilityMode.Proxy || mode == StrategyCompatibilityMode.Vpn
    val reason =
        when {
            !nfqwsOptionAllowed(name) || '\u0000' in arg -> StrategyCompatibilityReason.NfqwsRestricted
            nfqwsOptionRequiresValue(name) && value.isEmpty() -> StrategyCompatibilityReason.InvalidParameters
            name == "--lua-init" -> StrategyCompatibilityReason.NfqwsRestricted
            ordinary -> StrategyCompatibilityReason.NfqwsNeedsHelper
            else -> StrategyCompatibilityReason.NfqwsConditional
        }
    return StrategyCompatibilityRow("nfqws2", step, function ?: name.takeIf(DisplayOption::matches).orEmpty(), reason)
}
