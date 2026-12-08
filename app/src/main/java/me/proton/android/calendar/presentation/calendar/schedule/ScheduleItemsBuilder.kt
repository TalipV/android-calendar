package me.proton.android.calendar.presentation.calendar.schedule

import me.proton.android.calendar.common.utils.DateTimeUtilsImpl
import me.proton.android.calendar.domain.model.UiEvent
import me.proton.android.calendar.tavu.tasks.TaskTitle
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * TAVU: turns the events of a date range into the rows of the schedule view.
 *
 * Every month starts with a month header, every week with a week header ("7–13 Dec").
 * Days without events are left out, except today. Events spanning several days appear on each
 * of their days. Today gets a line at the current time.
 */
object ScheduleItemsBuilder {

    fun build(
        fromDate: LocalDate,
        toDate: LocalDate,
        events: List<UiEvent>,
        timeZoneId: String,
        today: LocalDate,
        now: ZonedDateTime,
        weekStart: DayOfWeek
    ): List<ScheduleItem> {
        // Open tasks of earlier days stay on their day and are also counted as "pending" on today (like Google)
        val zone = ZoneId.of(timeZoneId)
        val pendingTasks = events.filter { event ->
            TaskTitle.isTask(event.summary) && !TaskTitle.isDone(event.summary) &&
                event.dateStart.withZoneSameInstant(zone).toLocalDate().isBefore(today)
        }
        val eventsByDay = groupByDay(fromDate, toDate, events, timeZoneId)
        val items = mutableListOf<ScheduleItem>()

        var day = fromDate
        while (!day.isAfter(toDate)) {
            if (day == fromDate || day.dayOfMonth == 1) {
                items += ScheduleItem.MonthHeader(YearMonth.from(day))
            }
            if (day == fromDate || day.dayOfWeek == weekStart) {
                val weekFirstDay = day.with(TemporalAdjusters.previousOrSame(weekStart))
                items += ScheduleItem.WeekHeader(weekFirstDay, weekFirstDay.plusDays(6))
            }

            // events with a time first, then all-day and multi-day events (upstream's agenda: the other way round)
            val dayEvents = eventsByDay[day].orEmpty().sortedWith(
                compareBy({ it.isAllDay || !it.spansSingleDay() }, { it.dateStart }, { it.id }, { it.occurrenceNumber })
            )
            if (day == today) {
                // The now line goes before the first part-day event that starts after now, otherwise
                // after the last one (before the all-day events)
                val nowLineIndex = dayEvents
                    .indexOfFirst { !it.isAllDay && it.spansSingleDay() && it.dateStart.isAfter(now) }
                    .let { if (it == -1) dayEvents.count { e -> !e.isAllDay && e.spansSingleDay() } else it }
                items += ScheduleItem.Day(
                    day, dayEvents, isToday = true, nowLineIndex = nowLineIndex,
                    pendingTasks = pendingTasks.sortedBy { it.dateStart }
                )
            } else if (dayEvents.isNotEmpty()) {
                items += ScheduleItem.Day(day, dayEvents, isToday = false, nowLineIndex = null)
            }
            day = day.plusDays(1)
        }
        return items
    }

    private fun groupByDay(
        fromDate: LocalDate,
        toDate: LocalDate,
        events: List<UiEvent>,
        timeZoneId: String
    ): Map<LocalDate, List<UiEvent>> {
        val zone = ZoneId.of(timeZoneId)
        val result = mutableMapOf<LocalDate, MutableList<UiEvent>>()
        events.forEach { event ->
            val firstDay = maxOf(event.dateStart.withZoneSameInstant(zone).toLocalDate(), fromDate)
            val lastDay = minOf(event.dateEnd.withZoneSameInstant(zone).toLocalDate(), toDate)
            var day = firstDay
            while (!day.isAfter(lastDay)) {
                // same check as the agenda: all-day events and events ending at midnight do not
                // show up on the following day
                if (DateTimeUtilsImpl.startEndOverlapsWithFullDayRange(event.dateStart, event.dateEnd, day, day, timeZoneId)) {
                    result.getOrPut(day) { mutableListOf() } += event
                }
                day = day.plusDays(1)
            }
        }
        return result
    }
}
