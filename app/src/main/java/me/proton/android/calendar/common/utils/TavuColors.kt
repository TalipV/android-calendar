package me.proton.android.calendar.common.utils

import android.graphics.Color
import androidx.core.graphics.ColorUtils

/**
 * TAVU: shows event colors like Google Calendar (dark theme) instead of Proton's palette.
 *
 * Proton stores one of its 20 palette colors per event/calendar; events imported from Google got
 * the Proton color closest to their Google color. For display, every Proton palette color is
 * mapped back to the Google event color of the same hue. Stored data is not changed, and the
 * color picker in the event form still shows Proton's palette.
 *
 * Google values: tomato, banana, peacock and graphite are measured from screenshots of Google
 * Calendar (Android, dark theme); the others are estimates in the same style.
 */
object TavuColors {

    // Google Calendar event colors (Android app, dark theme)
    private const val TOMATO = "#DE583D"
    private const val FLAMINGO = "#E88A80"
    private const val TANGERINE = "#EB7B3A"
    private const val BANANA = "#E6BA57"
    private const val SAGE = "#4FBD87"
    private const val BASIL = "#3D9A68"
    private const val PEACOCK = "#5398CF"
    private const val BLUEBERRY = "#7385D6"
    private const val LAVENDER = "#9AA4E0"
    private const val GRAPE = "#A85CC0"
    private const val GRAPHITE = "#808080"

    // Proton palette (res/values/strings.xml) -> Google color
    private val protonToGoogle = mapOf(
        "#8080FF" to LAVENDER,
        "#EC3E7C" to FLAMINGO,
        "#DB60D6" to GRAPE,
        "#F78400" to TANGERINE,
        "#936D58" to GRAPHITE, // measured: Google graphite is imported as this
        "#5252CC" to BLUEBERRY,
        "#A839A4" to GRAPE,
        "#BA1E55" to TOMATO,
        "#C44800" to TOMATO, // measured: Google tomato is imported as this
        "#54473F" to GRAPHITE,
        "#415DF0" to BLUEBERRY,
        "#179FD9" to PEACOCK,
        "#1DA583" to SAGE,
        "#3CBB3A" to SAGE,
        "#B4A40E" to BANANA, // measured: Google banana is imported as this
        "#273EB2" to PEACOCK, // measured: Google peacock is imported as this
        "#0A77A6" to PEACOCK,
        "#0F735A" to BASIL,
        "#258723" to BASIL,
        "#807304" to BANANA,
    )

    /** The Google color for a Proton palette color; other colors are returned unchanged. */
    fun toGoogle(color: String): String = protonToGoogle[color.uppercase()] ?: color

    /** Text color on an event block of [color]: dark on light colors (e.g. banana), else white. */
    fun textColorOn(color: String): Int {
        val background = runCatching { Color.parseColor(color) }.getOrDefault(Color.GRAY)
        return if (ColorUtils.calculateLuminance(background) > 0.42) DARK_TEXT else Color.WHITE
    }

    private val DARK_TEXT = Color.parseColor("#2B1D0E")
}
