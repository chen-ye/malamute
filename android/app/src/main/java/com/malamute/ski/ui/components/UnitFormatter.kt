package com.malamute.ski.ui.components

import com.malamute.ski.routing.UnitSystem
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Tabular-numeral friendly unit and ETA formatting helpers honoring Metric/Imperial rider preferences.
 */
object UnitFormatter {
    private const val METERS_TO_FEET = 3.28084
    private const val METERS_PER_MILE = 1609.344

    fun formatDistance(meters: Double, unitSystem: UnitSystem): String {
        val safeM = meters.coerceAtLeast(0.0)
        return when (unitSystem) {
            UnitSystem.METRIC -> {
                if (safeM >= 1000.0) {
                    String.format(Locale.US, "%.1f km", safeM / 1000.0)
                } else {
                    "${safeM.roundToInt()} m"
                }
            }
            UnitSystem.IMPERIAL -> {
                val feet = safeM * METERS_TO_FEET
                if (feet >= 1000.0) {
                    String.format(Locale.US, "%.1f mi", safeM / METERS_PER_MILE)
                } else {
                    "${feet.roundToInt()} ft"
                }
            }
        }
    }

    fun formatVerticalDrop(dropMeters: Double, unitSystem: UnitSystem): String {
        val magnitude = abs(dropMeters)
        if (magnitude < 0.5) {
            return if (unitSystem == UnitSystem.METRIC) "0 m" else "0 ft"
        }
        return when (unitSystem) {
            UnitSystem.METRIC -> "-${magnitude.roundToInt()} m"
            UnitSystem.IMPERIAL -> "-${(magnitude * METERS_TO_FEET).roundToInt()} ft"
        }
    }

    fun formatElevation(meters: Double, unitSystem: UnitSystem): String {
        val safeM = meters.coerceAtLeast(0.0)
        val fmt = NumberFormat.getIntegerInstance(Locale.US)
        return when (unitSystem) {
            UnitSystem.METRIC -> "${fmt.format(safeM.roundToInt())} m"
            UnitSystem.IMPERIAL -> "${fmt.format((safeM * METERS_TO_FEET).roundToInt())} ft"
        }
    }

    fun formatEta(seconds: Double): String {
        if (seconds <= 0.0) return "0 min"
        val totalMinutes = ceil(seconds / 60.0).toInt().coerceAtLeast(1)
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return when {
            hours == 0 -> "$mins min"
            mins == 0 -> "$hours hr"
            else -> "${hours}h ${mins}m"
        }
    }

    fun formatEtaMinutesShort(seconds: Double): String {
        if (seconds <= 0.0) return "0m"
        if (seconds < 45.0) return "<1m"
        val totalMinutes = ceil(seconds / 60.0).toInt().coerceAtLeast(1)
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return when {
            hours == 0 -> "${mins}m"
            mins == 0 -> "${hours}h"
            else -> "${hours}h ${mins}m"
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
