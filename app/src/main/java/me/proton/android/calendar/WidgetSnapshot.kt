package me.proton.android.calendar

import biweekly.parameter.ParticipationStatus
import me.proton.android.calendar.common.utils.DateTimeUtilsImpl.formatTime
import me.proton.android.calendar.common.utils.EventUtilsImpl.calculateFullDayCounter
import me.proton.android.calendar.common.utils.EventUtilsImpl.formatFullDayCounter
import me.proton.android.calendar.common.utils.ICalUtilsImpl.explodeDayByDay
import me.proton.android.calendar.domain.ResourceProvider
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.UiEvent
import me.proton.android.calendar.tavu.tasks.TaskTitle
import me.proton.core.util.kotlin.takeIfNotBlank
import java.time.LocalDate
import java.time.ZoneId
import me.proton.android.calendar.common.utils.TavuDuration

// keeps the RemoteViews list within a single Binder transaction
internal const val MAX_WIDGET_EVENTS = 100

internal data class WidgetSnapshot(
    val events: List<WidgetEvent>,
    val statusText: String?,
    val showButtons: Boolean,
)

internal fun List<UiEvent>.toWidgetSnapshot(
    resourceProvider: ResourceProvider,
    fromDate: LocalDate,
    toDate: LocalDate,
    zoneId: ZoneId,
    is24Hour: Boolean,
): WidgetSnapshot {
    val widgetEvents = mutableListOf<WidgetEvent>()

    // TAVU: open tasks of earlier days become one "N pending tasks" row on today (the list
    // reaches back before fromDate for this, see CalendarWidgetUpdateCoordinator)
    val (pendingTasks, otherEvents) = this.partition { event ->
        TaskTitle.isTask(event.summary) && !TaskTitle.isDone(event.summary) &&
            event.dateStart.withZoneSameInstant(zoneId).toLocalDate().isBefore(fromDate)
    }

    otherEvents.explodeDayByDay(fromDate, toDate, zoneId.id)
        .toSortedMap()
        .forEach { entry ->
            if (widgetEvents.size >= MAX_WIDGET_EVENTS) return@forEach
            val sorted = entry.value
                // TAVU: open tasks stay visible after their time (until done)
                .filter { !it.isInThePast() || (TaskTitle.isTask(it.summary) && !TaskTitle.isDone(it.summary)) }
                // TAVU: done tasks never show in the widget
                .filterNot { TaskTitle.isTask(it.summary) && TaskTitle.isDone(it.summary) }
                .distinctBy { Triple(it.id, it.calendarId, it.occurrenceNumber) }
                // TAVU: events with a time first, then all-day and multi-day events (upstream: all-day first)
                .sortedWith(compareBy({ it.isAllDay || !it.spansSingleDay() }, { it.dateStart }, { it.summary }))

            sorted.forEachIndexed { index, e ->
                if (widgetEvents.size >= MAX_WIDGET_EVENTS) return@forEachIndexed
                widgetEvents.add(
                    e.toWidgetEvent(
                        resourceProvider = resourceProvider,
                        happensOn = entry.key,
                        timeZoneId = zoneId.id,
                        showDateColumn = index == 0,
                        showBottomSpacing = index == sorted.size - 1,
                        showNoEventsToday = false,
                        is24Hour = is24Hour,
                    )
                )
            }
        }

    if (pendingTasks.isNotEmpty()) {
        // TAVU: the pending row takes the date column of today
        val first = widgetEvents.firstOrNull()
        if (first != null && first.happensOn == fromDate) widgetEvents[0] = first.copy(showDateColumn = false)
        widgetEvents.add(
            0,
            WidgetEvent(
                id = "tavu-pending",
                calendarId = "",
                summary = "",
                subheaderContent = "",
                isCancelledOrDeclined = false,
                needsAction = false,
                failedToDecrypt = false,
                happensOn = fromDate,
                showDateColumn = true,
                showBottomSpacing = first == null || first.happensOn != fromDate,
                showNoEventsToday = false,
                fullDayCounter = null,
                occurrenceNumber = 0,
                color = "#292D38",
                pendingTaskCount = pendingTasks.size,
            )
        )
    } else if (widgetEvents.isNotEmpty() && widgetEvents.first().happensOn != fromDate) {
        widgetEvents.add(
            0,
            widgetEvents.first().copy(
                happensOn = LocalDate.now(),
                showDateColumn = true,
                showBottomSpacing = true,
                showNoEventsToday = true,
                color = resourceProvider.provideString(R.color.separator_norm)
            )
        )
    }

    if (widgetEvents.size > MAX_WIDGET_EVENTS) widgetEvents.subList(MAX_WIDGET_EVENTS, widgetEvents.size).clear()

    widgetEvents.removeLastOrNull()?.let { widgetEvents.add(it.copy(showBottomSpacing = false)) }

    return WidgetSnapshot(
        events = widgetEvents,
        statusText = when {
            widgetEvents.isEmpty() -> resourceProvider.provideString(R.string.calendar_widget_no_upcoming_events)
            else -> null
        },
        showButtons = true
    )
}

private fun UiEvent.toWidgetEvent(
    happensOn: LocalDate,
    timeZoneId: String,
    showDateColumn: Boolean,
    showBottomSpacing: Boolean,
    showNoEventsToday: Boolean,
    is24Hour: Boolean,
    resourceProvider: ResourceProvider,
): WidgetEvent {
    val fullDayCounter = this.calculateFullDayCounter(happensOn)

    val fullDayCounterString = if (fullDayCounter.second > 1) {
        this.formatFullDayCounter(happensOn)
    } else null

    val isTask = TaskTitle.isTask(this.summary)
    val dateText = if (isTask) {
        // TAVU: tasks show only their time, nothing when they are all-day (like Google)
        if (this.isAllDay) "" else this.dateStart.formatTime(timeZoneId, is24Hour)
    } else if (this.isAllDay) {
        "" // TAVU: no "All day" line, saves space (like Google)
    } else {
        if (fullDayCounter.second > 1) { // multi-day part-day
            when (fullDayCounter.first) {
                1 -> { // first day
                    resourceProvider.provideString(
                        R.string.calendar_widget_part_day_event_starts_at,
                        this.dateStart.formatTime(timeZoneId, is24Hour)
                    )
                }

                fullDayCounter.second -> { // last day
                    resourceProvider.provideString(
                        R.string.calendar_widget_part_day_event_ends_at,
                        this.dateEnd.formatTime(timeZoneId, is24Hour)
                    )
                }

                else -> { // day in the middle
                    "" // TAVU: no "All day" line
                }
            }
        } else { // single-day part-day
            "${
                dateStart.formatTime(
                    timeZoneId,
                    is24Hour
                )
            }–${dateEnd.formatTime(timeZoneId, is24Hour)}${TavuDuration.suffix(dateStart, dateEnd)}" // TAVU: length
        }
    }

    // TAVU: no leading " • " when there is no time
    val subheaderContent = listOfNotNull(dateText.takeIfNotBlank(), this.location?.takeIfNotBlank()).joinToString(" • ")

    return WidgetEvent(
        id = this.id,
        calendarId = this.calendarId,
        summary = TaskTitle.display(this.summary)?.replace("\n", " ")?.takeIfNotBlank()
            ?: resourceProvider.provideString(R.string.default_event_summary),
        subheaderContent = subheaderContent,
        happensOn = happensOn,
        showDateColumn = showDateColumn,
        showBottomSpacing = showBottomSpacing,
        showNoEventsToday = showNoEventsToday,
        fullDayCounter = fullDayCounterString,
        occurrenceNumber = this.occurrenceNumber,
        color = this.displayColor,
        // TAVU: done tasks are struck through like cancelled events
        isCancelledOrDeclined = this.decryptionStatus == Event.DecryptionStatus.Success &&
            (this.isCancelled() || participationStatus == ParticipationStatus.DECLINED || TaskTitle.isDone(this.summary)),
        isTask = isTask,
        isTaskDone = TaskTitle.isDone(this.summary),
        needsAction = !this.isCancelled() && participationStatus == ParticipationStatus.NEEDS_ACTION,
        failedToDecrypt = this.decryptionStatus is Event.DecryptionStatus.Failure
    )
}
