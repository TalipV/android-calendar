package me.proton.android.calendar.common.utils

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.graphics.ColorUtils
import java.time.Duration
import java.time.ZonedDateTime

/**
 * TAVU: the length of an event after its time range, "15:00–16:30 (1:30)", in a fainter color so the
 * times stay in front. Only for events with a time that last less than a day.
 */
object TavuDuration {

    private const val FADED_ALPHA = 0.6f
    private val DURATION = Regex(""" \(\d+:\d{2}\)""")

    /** "1:30"; null for no length or a day or more. */
    fun text(start: ZonedDateTime, end: ZonedDateTime): String? {
        val minutes = Duration.between(start, end).toMinutes()
        if (minutes <= 0 || minutes >= 24 * 60) return null
        return "%d:%02d".format(minutes / 60, minutes % 60)
    }

    /** " (1:30)", or "" (for texts that get their color later, see [fade]). */
    fun suffix(start: ZonedDateTime, end: ZonedDateTime): String = text(start, end)?.let { " ($it)" } ?: ""

    /** [range] with the faded length after it. */
    fun append(range: CharSequence, start: ZonedDateTime, end: ZonedDateTime, textColor: Int): CharSequence =
        fade(SpannableStringBuilder(range).append(suffix(start, end)), textColor)

    /** Fades every " (1:30)" in [text] (written by [suffix]). */
    fun fade(text: CharSequence, textColor: Int): CharSequence {
        val matches = DURATION.findAll(text).toList()
        if (matches.isEmpty()) return text
        val faded = ColorUtils.setAlphaComponent(textColor, (Color.alpha(textColor) * FADED_ALPHA).toInt())
        return SpannableStringBuilder(text).apply {
            matches.forEach { setSpan(ForegroundColorSpan(faded), it.range.first, it.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
    }
}
