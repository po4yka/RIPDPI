package com.poyka.ripdpi.ui.components.profiles

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.session.config.ProfileReachabilityWarning
import com.poyka.ripdpi.service.session.config.profileReachabilityWarning
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.coroutines.delay

private const val DraftDebounceMillis = 250L

@Composable
internal fun ProfileReachabilityNotice(commandLine: String) {
    if (commandLine.isBlank()) return
    var warning by remember(commandLine) { mutableStateOf<ProfileReachabilityWarning?>(null) }
    LaunchedEffect(commandLine) {
        delay(DraftDebounceMillis)
        warning = profileReachabilityWarning(commandLine)
    }
    warning?.let {
        val message =
            if (it.initialSelectionOnly) {
                R.string.config_profiles_skipped_initially
            } else {
                R.string.config_profiles_unreachable
            }
        Text(
            text = stringResource(message, it.coveringGroup, formatGroupNumbers(it.affectedGroups)),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = RipDpiThemeTokens.type.secondaryBody,
            color = RipDpiThemeTokens.colors.warning,
        )
    }
}

private fun formatGroupNumbers(groups: List<Int>): String =
    buildList {
        var start = 0
        while (start < groups.size) {
            var end = start
            while (end < groups.lastIndex && groups[end + 1] == groups[end] + 1) end++
            add(if (start == end) groups[start].toString() else "${groups[start]}–${groups[end]}")
            start = end + 1
        }
    }.joinToString(", ")
