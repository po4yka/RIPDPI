package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.core.runtime.probe.ProfileAddressNativeBindings
import com.poyka.ripdpi.service.packetbackend.isNativeProxyCommand
import com.poyka.ripdpi.utility.shellSplit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val MaxAnalyzedCommandChars = 256 * 1024

data class ProfileReachabilityWarning(
    val coveringGroup: Int,
    val affectedGroups: List<Int>,
    val initialSelectionOnly: Boolean,
)

suspend fun profileReachabilityWarning(commandLine: String): ProfileReachabilityWarning? =
    withContext(Dispatchers.Default) {
        if (commandLine.length > MaxAnalyzedCommandChars) return@withContext null
        val args = shellSplit(commandLine)
        val first = args.firstOrNull() ?: return@withContext null
        if (first == "nfqws2") {
            return@withContext nfqwsProfileShadow(args)?.let { shadow ->
                ProfileReachabilityWarning(
                    shadow.coveringProfile,
                    (shadow.coveringProfile + 1..shadow.lastProfile).toList(),
                    initialSelectionOnly = false,
                )
            }
        }
        if (!isNativeProxyCommand(first)) return@withContext null
        val groups =
            try {
                ProfileAddressNativeBindings.shadowedGroups(commandLine)
            } catch (_: RuntimeException) {
                return@withContext null
            } catch (_: LinkageError) {
                return@withContext null
            }
        if (groups.size < 2) return@withContext null
        ProfileReachabilityWarning(groups.first(), groups.drop(1), initialSelectionOnly = true)
    }
