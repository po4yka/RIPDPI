package com.poyka.ripdpi.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.poyka.ripdpi.R

internal fun launchSettingsIntents(
    context: Context,
    intents: List<Intent>,
) {
    val opened =
        intents.any { intent ->
            try {
                context.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
    if (!opened) Toast.makeText(context, R.string.settings_system_screen_unavailable, Toast.LENGTH_LONG).show()
}
