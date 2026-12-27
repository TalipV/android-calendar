package me.proton.android.calendar.common.utils

import android.graphics.Color
import androidx.core.graphics.ColorUtils

/**
 * TAVU: shows event colors in the style of Google Calendar (dark theme) instead of Proton's palette.
 *
 * Proton stores one of its 20 palette colors per event/calendar; events imported from Google got
 * the Proton color closest to their Google color. For display, every Proton palette color has its
 * own softer color, also in the color pickers, so an event looks like the color that was picked.
 * Stored data is not changed (the web app shows Proton's palette).
 *
 * Copper, olive, cobalt and sahara are measured from screenshots of Google Calendar (Android, dark
 * theme): tomato, banana, peacock and graphite are imported as these. The others are our own.
 */
object TavuColors {

    // Proton palette (res/values/strings.xml) -> shown color; all shown colors must differ
    private val protonToGoogle = mapOf(
        "#8080FF" to "#9AA4E0", // purple
        "#EC3E7C" to "#E87896", // strawberry
        "#DB60D6" to "#D282D2", // pink
        "#F78400" to "#F0923C", // carrot
        "#936D58" to "#808080", // sahara: Google graphite
        "#5252CC" to "#6658BE", // enzian
        "#A839A4" to "#A854A8", // plum
        "#BA1E55" to "#BA4468", // cerise
        "#C44800" to "#DE583D", // copper: Google tomato
        "#54473F" to "#685C54", // soil
        "#415DF0" to "#6480EA", // slateblue
        "#179FD9" to "#42B4DC", // pacific
        "#1DA583" to "#40B49C", // reef
        "#3CBB3A" to "#6CC264", // fern
        "#B4A40E" to "#E6BA57", // olive: Google banana
        "#273EB2" to "#5398CF", // cobalt: Google peacock
        "#0A77A6" to "#387E9E", // ocean
        "#0F735A" to "#2F8270", // pine
        "#258723" to "#4A9450", // forest
        "#807304" to "#9A8E40", // pickle
    )

    /** The shown color for a Proton palette color; other colors are returned unchanged. */
    fun toGoogle(color: String): String = protonToGoogle[color.uppercase()] ?: color

    /** Text color on an event block of [color]: dark on light colors (e.g. banana), else white. */
    fun textColorOn(color: String): Int {
        val background = runCatching { Color.parseColor(color) }.getOrDefault(Color.GRAY)
        return if (ColorUtils.calculateLuminance(background) > 0.42) DARK_TEXT else Color.WHITE
    }

    private val DARK_TEXT = Color.parseColor("#2B1D0E")
}
