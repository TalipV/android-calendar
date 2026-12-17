package me.proton.android.calendar.tavu.background

import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.proton.android.calendar.common.utils.ICalUtilsImpl
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.UiEvent

/**
 * TAVU: events that are being saved or deleted in the background (see `EventViewModel`). Every event
 * list of the app (`CalendarViewModel.getUiEventsLookupFlow`) shows the change at once, from the
 * local state, instead of only after the server answered (about two seconds):
 * - a new event is added to the lists,
 * - an edited event replaces its old version,
 * - a deleted event (or occurrence) leaves the lists.
 * After the server answered the lists show the stored state again; on failure the old state comes
 * back. Saves only for events that do not repeat (and did not repeat before).
 */
object TavuPendingEvents {

    private class Entry(
        val key: Long,
        val event: Event,
        val originalId: String?,
        val saved: Boolean = false
    ) {
        val shownId get() = originalId ?: "$PENDING_ID_PREFIX$key"
    }

    /** Hidden while deleting: [occurrence] only, occurrences from [fromOccurrence] on, or all (both null). */
    private class Hidden(val key: Long, val eventId: String, val occurrence: Int?, val fromOccurrence: Int?)

    private class State(
        val entries: List<Entry> = emptyList(),
        val hidden: List<Hidden> = emptyList(),
        /** id shown for a new event -> its stored id and calendar id (after the save) */
        val stored: Map<String, Pair<String, String>> = emptyMap()
    )

    private val counter = AtomicLong()
    private val state = MutableStateFlow(State())

    /** Changes whenever the pending changes change; the lists apply [apply] again then. */
    val changes: StateFlow<*> = state

    /** Whether [event] (saved over [original], null for a new one) can be shown at once. */
    fun canShow(event: Event, original: Event?): Boolean =
        !event.isPartOfChain() && original?.isPartOfChain() != true

    /** Starts showing [event]; returns the key for [saved] / [failed]. */
    fun add(event: Event, originalId: String?): Long {
        val key = counter.incrementAndGet()
        // the form keeps the last day of an all-day event; stored events end the day after (like saving does)
        val shown = Event.from(event).also { copy ->
            val zone = copy.defaultTimeZone
            if (copy.isAllDay() && zone != null) {
                runCatching { with(ICalUtilsImpl) { copy.iCalendar.adjustOutgoingAllDayEvent(zone) } }
            }
        }
        state.update { State(it.entries + Entry(key, shown, originalId), it.hidden, it.stored) }
        removeLater(key, MAX_SHOW_MILLIS) // never stays for good, whatever happens to the save
        return key
    }

    /**
     * The save worked ([storedId] / [storedCalendarId]: the stored new event, if known): the lists show
     * the stored event as soon as they have it (same title, start and end); until then, or
     * [SAVED_SHOW_MILLIS] at most, the pending one stays.
     */
    fun saved(key: Long, storedId: String?, storedCalendarId: String?) {
        state.update { s ->
            val entry = s.entries.firstOrNull { it.key == key }
            val stored = if (entry != null && entry.originalId == null && storedId != null && storedCalendarId != null) {
                s.stored + (entry.shownId to (storedId to storedCalendarId))
            } else s.stored
            State(
                s.entries.map { if (it.key == key) Entry(it.key, it.event, it.originalId, saved = true) else it },
                s.hidden,
                stored
            )
        }
        removeLater(key, SAVED_SHOW_MILLIS)
    }

    /** Hides [eventId] while it is deleted (see [Hidden]); returns the key for [deleted] / [failed]. */
    fun hide(eventId: String, occurrence: Int? = null, fromOccurrence: Int? = null): Long {
        val key = counter.incrementAndGet()
        state.update { State(it.entries, it.hidden + Hidden(key, eventId, occurrence, fromOccurrence), it.stored) }
        removeLater(key, MAX_SHOW_MILLIS)
        return key
    }

    /** The delete worked: stays hidden until the lists have caught up. */
    fun deleted(key: Long) = removeLater(key, SAVED_SHOW_MILLIS)

    /** The save or delete failed: the lists show the old state again. */
    fun failed(key: Long) = remove(key)

    private fun removeLater(key: Long, millis: Long) {
        TavuBackground.scope.launch {
            delay(millis)
            remove(key)
        }
    }

    private fun remove(key: Long) = state.update { s ->
        State(s.entries.filterNot { it.key == key }, s.hidden.filterNot { it.key == key }, s.stored)
    }

    /**
     * For the event details: waits until a pending save of [eventId] is done, so the details show the
     * stored event. Returns the stored id and calendar id (a new event gets its real id only then).
     */
    suspend fun awaitStored(eventId: String, calendarId: String?): Pair<String, String?> {
        withTimeoutOrNull(AWAIT_MILLIS) {
            state.first { s ->
                eventId in s.stored || s.entries.none { !it.saved && it.shownId == eventId }
            }
        }
        val stored = state.value.stored[eventId] ?: return eventId to calendarId
        return stored.first to stored.second
    }

    /** Puts the pending changes into [result], a list for [fromDate] to [toDate] in [timeZoneId]. */
    fun apply(
        result: CalendarsRepository.GetEventsResult<UiEvent>,
        fromDate: LocalDate,
        toDate: LocalDate,
        timeZoneId: String
    ): CalendarsRepository.GetEventsResult<UiEvent> {
        val current = state.value
        if (current.entries.isEmpty() && current.hidden.isEmpty() ||
            result !is CalendarsRepository.GetEventsResult.Success
        ) return result

        val zone = ZoneId.of(timeZoneId)
        val windowStart = fromDate.atStartOfDay(zone)
        val windowEnd = toDate.plusDays(1).atStartOfDay(zone)
        var events = result.events

        for (hidden in current.hidden) {
            events = events.filterNot { it.id == hidden.eventId && hidden.covers(it.occurrenceNumber) }
        }

        for (entry in current.entries) {
            // deleted meanwhile (by its shown, stored or original id)
            val ids = setOfNotNull(entry.shownId, entry.originalId, current.stored[entry.shownId]?.first)
            if (current.hidden.any { it.eventId in ids }) continue
            val shown = runCatching { toUiEvent(entry, timeZoneId) }.getOrNull() ?: continue
            // after the save: the stored version is there (same UID; the event does not repeat), so it takes over
            if (entry.saved && events.any { it.uid == shown.uid && it.id != entry.originalId || it.matches(shown) }) continue

            if (entry.originalId != null) {
                events = events.filterNot { it.id == entry.originalId }
            }
            val inWindow = if (shown.dateStart == shown.dateEnd) {
                !shown.dateStart.isBefore(windowStart) && shown.dateStart.isBefore(windowEnd)
            } else {
                shown.dateEnd.isAfter(windowStart) && shown.dateStart.isBefore(windowEnd)
            }
            if (inWindow) events = events + shown
        }
        return result.copy(events = events)
    }

    private fun Hidden.covers(occurrenceNumber: Int): Boolean = when {
        occurrence != null -> occurrenceNumber == occurrence
        fromOccurrence != null -> occurrenceNumber >= fromOccurrence
        else -> true
    }

    private fun toUiEvent(entry: Entry, timeZoneId: String): UiEvent =
        entry.event.toUiEvent(emptyList(), timeZoneId, isFreeUser = false).copy(
            id = entry.shownId,
            decryptionStatus = Event.DecryptionStatus.Success,
            isSkeleton = false
        )

    private fun UiEvent.matches(other: UiEvent): Boolean =
        summary.orEmpty() == other.summary.orEmpty() &&
            dateStart.toInstant() == other.dateStart.toInstant() &&
            dateEnd.toInstant() == other.dateEnd.toInstant() &&
            isAllDay == other.isAllDay

    private const val PENDING_ID_PREFIX = "tavu-pending-"
    private const val SAVED_SHOW_MILLIS = 10_000L
    private const val MAX_SHOW_MILLIS = 120_000L
    private const val AWAIT_MILLIS = 60_000L
}
