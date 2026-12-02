package me.proton.android.calendar.presentation.calendar.schedule

import me.proton.android.calendar.common.utils.DateTimeUtilsImpl
import me.proton.android.calendar.common.utils.ICalUtilsImpl.sortUiEventsForAgendaView
import me.proton.android.calendar.domain.model.UiEvent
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

            val dayEvents = eventsByDay[day].orEmpty().sortUiEventsForAgendaView(timeZoneId)
            val isToday = day == today
            if (isToday) {
                items += todayRows(day, dayEvents, now)
            } else {
                dayEvents.forEachIndexed { index, event ->
                    items += ScheduleItem.EventRow(day, event, showDayLabel = index == 0, isToday = false)
                }
            }
            day = day.plusDays(1)
        }
        return items
    }

    private fun todayRows(day: LocalDate, dayEvents: List<UiEvent>, now: ZonedDateTime): List<ScheduleItem> {
        if (dayEvents.isEmpty()) return listOf(ScheduleItem.EmptyDay(day))

        // The now line goes before the first part-day event that starts after now
        val nowIndex = dayEvents.indexOfFirst { !it.isAllDay && it.spansSingleDay() && it.dateStart.isAfter(now) }
            .let { if (it == -1) dayEvents.size else it }

        val rows = mutableListOf<ScheduleItem>()
        dayEvents.forEachIndexed { index, event ->
            if (index == nowIndex) rows += ScheduleItem.NowLine(day, showDayLabel = rows.isEmpty())
            rows += ScheduleItem.EventRow(day, event, showDayLabel = rows.isEmpty(), isToday = true)
        }
        if (nowIndex == dayEvents.size) rows += ScheduleItem.NowLine(day, showDayLabel = false)
        return rows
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
