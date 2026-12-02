package me.proton.android.calendar.presentation.calendar.schedule

import me.proton.android.calendar.domain.model.UiEvent
import java.time.LocalDate
import java.time.YearMonth

/**
 * TAVU: one row of the schedule view (continuous list of days, like Google Calendar's "Schedule").
 */
sealed class ScheduleItem {
    abstract val key: String
    abstract val date: LocalDate

    data class MonthHeader(val month: YearMonth) : ScheduleItem() {
        override val key get() = "m-$month"
        override val date: LocalDate get() = month.atDay(1)
    }

    data class WeekHeader(override val date: LocalDate, val weekEnd: LocalDate) : ScheduleItem() {
        override val key get() = "w-$date"
    }

    /** An event on [date]; [showDayLabel] is true for the first row of the day. */
    data class EventRow(
        override val date: LocalDate,
        val event: UiEvent,
        val showDayLabel: Boolean,
        val isToday: Boolean
    ) : ScheduleItem() {
        override val key get() = "e-$date-${event.id}-${event.occurrenceNumber}"
    }

    /** Today without events (other days without events are left out). */
    data class EmptyDay(override val date: LocalDate) : ScheduleItem() {
        override val key get() = "x-$date"
    }

    /** Line that marks the current time inside today. */
    data class NowLine(override val date: LocalDate, val showDayLabel: Boolean) : ScheduleItem() {
        override val key get() = "n-$date"
    }

    /** The first row of a day carries the day label (weekday and day number). */
    val isDayRow: Boolean get() = this is EventRow || this is EmptyDay || this is NowLine
}
