package me.proton.android.calendar.tavu.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import me.proton.android.calendar.data.api.ApiResponse
import me.proton.android.calendar.data.api.EventResponse
import me.proton.android.calendar.data.db.AppDatabase
import me.proton.android.calendar.data.entity.toEventEntity
import me.proton.android.calendar.data.entity.toEventEntityMetadata
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.Logger
import me.proton.android.calendar.domain.api.CalendarsApi
import me.proton.android.calendar.domain.model.Calendar
import me.proton.android.calendar.domain.model.filterVisibleCalendars
import me.proton.android.calendar.domain.usecase.FetchEventsUseCase
import me.proton.android.calendar.domain.usecase.GetEventWithCommentsUseCase
import me.proton.android.calendar.domain.usecase.IndexEventForSearchUseCase
import me.proton.android.calendar.domain.usecase.UpdateEventOccurrencesUseCase
import me.proton.core.domain.entity.UserId
import javax.inject.Inject

/**
 * TAVU: fast parts for upstream's `FetchCalendarsWorker`, which requested every event on its own
 * and decrypted every event twice, once inside a database transaction.
 */
class SearchDownload @Inject constructor(
    private val calendarsApi: CalendarsApi,
    private val calendarsRepository: CalendarsRepository,
    private val database: AppDatabase,
    private val fetchEventsUseCase: FetchEventsUseCase,
    private val getEventWithCommentsUseCase: GetEventWithCommentsUseCase,
    private val indexEventForSearchUseCase: IndexEventForSearchUseCase,
    private val updateEventOccurrencesUseCase: UpdateEventOccurrencesUseCase,
    private val logger: Logger
) {
    /** The search shows only visible calendars. */
    suspend fun calendars(userId: UserId): List<Calendar> =
        calendarsRepository.selectAllCalendars(userId.id).filterVisibleCalendars()

    /** Makes the events that are on the device already searchable, without any download. */
    suspend fun indexStored(userId: UserId, calendars: List<Calendar>) = calendars.forEach { calendar ->
        database.eventsDao().selectEventsByCalendar(calendar.id).chunked(PAGE_SIZE).forEach {
            indexEventForSearchUseCase.execute(userId.id, it)
        }
    }

    /** Events after [lastEventId] in whole pages; one by one if the server does not offer pages. */
    fun fetch(userId: UserId, calendarId: String, lastEventId: String?, scope: CoroutineScope): ReceiveChannel<List<EventResponse>> {
        val batches = Channel<List<EventResponse>>(2)
        scope.launch {
            val error = runCatching { sendPages(userId, calendarId, lastEventId, scope, batches) }.exceptionOrNull()
            batches.close(error)
        }
        return batches
    }

    private suspend fun sendPages(
        userId: UserId,
        calendarId: String,
        lastEventId: String?,
        scope: CoroutineScope,
        batches: Channel<List<EventResponse>>
    ) {
        val seen = HashSet<String>()
        lastEventId?.let { seen += it }
        var beginId = lastEventId
        while (true) {
            val events = when (val response = calendarsApi.getEventsForExport(userId, calendarId, PAGE_SIZE, beginId)) {
                is ApiResponse.Success -> response.data.events
                is ApiResponse.Exception -> throw Exception("Events could not be downloaded", response.exception)
                is ApiResponse.Error ->
                    if (response.httpCode in 400..499 && response.httpCode != HTTP_TOO_MANY_REQUESTS) null
                    else throw Exception("Events could not be downloaded: ${response.error}")
            }
            // no pages, pages without content, or a page that ignores where to begin
            val unusable = events == null ||
                (events.isNotEmpty() && events.all { it.sharedEvents.isEmpty() }) ||
                (events.size > 1 && events.all { it.id in seen })
            if (unusable) {
                logger.w("TAVU search: no pages of events, downloading one by one")
                for (batch in fetchEventsUseCase.fetchForExport(userId, calendarId, beginId, scope)) batches.send(batch)
                return
            }
            val newEvents = events.orEmpty().filter { seen.add(it.id) }
            if (newEvents.isEmpty()) return
            batches.send(newEvents.map { withAllAttendees(userId, it) })
            beginId = newEvents.last().id
        }
    }

    private suspend fun withAllAttendees(userId: UserId, event: EventResponse): EventResponse {
        if (event.attendeesInfo?.moreAttendees != 1) return event
        val response = getEventWithCommentsUseCase.execute(userId, event.calendarId, event.id)
        return if (response is ApiResponse.Success) response.data.event else event
    }

    /** Stores the events in one transaction, then makes them searchable (decrypting in parallel). */
    suspend fun store(userId: UserId, calendarId: String, events: List<EventResponse>) {
        if (events.isEmpty() || !calendarsRepository.hasCalendar(calendarId)) return
        val entities = events.map { it.toEventEntity() }
        database.inTransaction {
            entities.forEach {
                if (!database.eventsDao().hasEventWithHigherOrEqualModifyTime(it.id, it.calendarId, it.modifyTime)) {
                    database.eventsDao().updateOrInsert(it)
                }
            }
            events.filter { it.sharedEventId != null }.forEach {
                updateEventOccurrencesUseCase.execute(userId.id, it.toEventEntityMetadata())
            }
        }
        // after storing: the search reads the stored events
        indexEventForSearchUseCase.execute(userId.id, entities)
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val HTTP_TOO_MANY_REQUESTS = 429
    }
}
