package com.poyka.ripdpi.platform.locale

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import kotlin.math.roundToLong

internal fun StringResolver.speedLabel(bitsPerSecond: Double): String =
    when {
        bitsPerSecond >= RoundsUpToMegabit -> {
            getString(R.string.unit_megabits_per_second_format, bitsPerSecond / BitsPerMegabit)
        }

        bitsPerSecond >= RoundsUpToKilobit -> {
            getString(R.string.unit_kilobits_per_second_format, bitsPerSecond / BitsPerKilobit)
        }

        else -> {
            getString(R.string.unit_bits_per_second_format, bitsPerSecond.roundToLong())
        }
    }

internal fun StringResolver.durationLabel(durationMs: Long): String {
    val totalSeconds = (durationMs / MillisecondsPerSecond).coerceAtLeast(0L)
    val hours = totalSeconds / SecondsPerHour
    val minutes = (totalSeconds % SecondsPerHour) / SecondsPerMinute
    val seconds = totalSeconds % SecondsPerMinute
    return when {
        hours > 0L -> getString(R.string.diagnostics_duration_hours_format, hours, minutes)
        minutes > 0L -> getString(R.string.diagnostics_duration_minutes_format, minutes, seconds)
        else -> getString(R.string.diagnostics_duration_seconds_format, seconds)
    }
}

internal fun StringResolver.millisecondsLabel(milliseconds: Long): String =
    getString(R.string.unit_milliseconds_format, milliseconds)

internal fun StringResolver.millisecondsLabel(milliseconds: Double): String =
    if (milliseconds % 1.0 == 0.0) {
        millisecondsLabel(milliseconds.toLong())
    } else {
        getString(R.string.unit_milliseconds_decimal_format, milliseconds)
    }

internal const val BitsPerByte = 8.0
private const val BitsPerKilobit = 1_000.0
private const val BitsPerMegabit = 1_000_000.0

private const val RoundsUpToKilobit = 999.5
private const val RoundsUpToMegabit = 999_950.0
private const val MillisecondsPerSecond = 1_000L
private const val SecondsPerMinute = 60L
private const val SecondsPerHour = 3_600L
