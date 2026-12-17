package me.proton.android.calendar.tavu.background

import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.UiEvent

/**
 * TAVU: events that are being saved in the background (see `EventViewModel.tavuSaveInBackground`).
 * Every event list of the app (`CalendarViewModel.getUiEventsLookupFlow`) shows them at once, from
 * the local state of the form, instead of only after the server answered (about two seconds):
 * - a new event is added to the lists,
 * - an edited event replaces its old version.
 * After the save the lists show the stored event again; on failure the old state comes back.
 * Only events that do not repeat (and did not repeat before), the other cases keep upstream's way.
 */
object TavuPendingEvents {

    private class Entry(
        val key: Long,
        val event: Event,
        val originalId: String?,
        val saved: Boolean = false
    )

    private val counter = AtomicLong()
    private val entries = MutableStateFlow<List<Entry>>(emptyList())

    /** Changes whenever the pending events change; the lists apply [apply] again then. */
    val changes: StateFlow<*> = entries

    /** Whether [event] (saved over [original], null for a new one) can be shown at once. */
    fun canShow(event: Event, original: Event?): Boolean =
        !event.isPartOfChain() && original?.isPartOfChain() != true

    /** Starts showing [event]; returns the key for [saved] / [failed]. */
    fun add(event: Event, originalId: String?): Long {
        val key = counter.incrementAndGet()
        entries.update { it + Entry(key, event, originalId) }
        // never stays for good, whatever happens to the save
        TavuBackground.scope.launch {
            delay(MAX_SHOW_MILLIS)
            remove(key)
        }
        return key
    }

    /**
     * The save worked: the lists show the stored event as soon as they have it (same title, start and
     * end); until then, or [SAVED_SHOW_MILLIS] at most, the pending one stays.
     */
    fun saved(key: Long) {
        entries.update { list -> list.map { if (it.key == key) Entry(it.key, it.event, it.originalId, saved = true) else it } }
        TavuBackground.scope.launch {
            delay(SAVED_SHOW_MILLIS)
            remove(key)
        }
    }

    /** The save failed: the lists show the old state again. */
    fun failed(key: Long) = remove(key)

    private fun remove(key: Long) = entries.update { list -> list.filterNot { it.key == key } }

    /** Puts the pending events into [result], a list for [fromDate] to [toDate] in [timeZoneId]. */
    fun apply(
        result: CalendarsRepository.GetEventsResult<UiEvent>,
        fromDate: LocalDate,
        toDate: LocalDate,
        timeZoneId: String
    ): CalendarsRepository.GetEventsResult<UiEvent> {
        val current = entries.value
        if (current.isEmpty() || result !is CalendarsRepository.GetEventsResult.Success) return result

        val zone = ZoneId.of(timeZoneId)
        val windowStart = fromDate.atStartOfDay(zone)
        val windowEnd = toDate.plusDays(1).atStartOfDay(zone)
        var events = result.events

        for (entry in current) {
            val shown = runCatching { toUiEvent(entry, timeZoneId) }.getOrNull() ?: continue
            // after the save: the stored version is there, so it takes over
            if (entry.saved && events.any { it.matches(shown) }) continue

            if (entry.originalId != null) {
                events = events.filterNot { it.id == entry.originalId }
            }
            if (shown.dateEnd.isAfter(windowStart) && shown.dateStart.isBefore(windowEnd) ||
                shown.dateStart == shown.dateEnd && !shown.dateStart.isBefore(windowStart) &&
                shown.dateStart.isBefore(windowEnd)
            ) {
                events = events + shown
            }
        }
        return result.copy(events = events)
    }

    private fun toUiEvent(entry: Entry, timeZoneId: String): UiEvent =
        entry.event.toUiEvent(emptyList(), timeZoneId, isFreeUser = false).copy(
            id = entry.originalId ?: "tavu-pending-${entry.key}",
            decryptionStatus = Event.DecryptionStatus.Success,
            isSkeleton = false
        )

    private fun UiEvent.matches(other: UiEvent): Boolean =
        summary.orEmpty() == other.summary.orEmpty() &&
            dateStart.toInstant() == other.dateStart.toInstant() &&
            dateEnd.toInstant() == other.dateEnd.toInstant() &&
            isAllDay == other.isAllDay

    private const val SAVED_SHOW_MILLIS = 10_000L
    private const val MAX_SHOW_MILLIS = 120_000L
}
