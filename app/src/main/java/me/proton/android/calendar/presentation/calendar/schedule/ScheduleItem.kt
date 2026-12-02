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

    /**
     * A day with its events (sorted; tasks are events too, see `tavu.tasks.TaskTitle`). For
     * today, [nowLineIndex] is the position of the current-time line among the events (null on
     * other days); today without events has an empty [events] list.
     */
    data class Day(
        override val date: LocalDate,
        val events: List<UiEvent>,
        val isToday: Boolean,
        val nowLineIndex: Int?,
        /** Today only: open tasks of earlier days ("N pending tasks"), oldest first. */
        val pendingTasks: List<UiEvent> = emptyList()
    ) : ScheduleItem() {
        override val key get() = "d-$date"
    }
}
