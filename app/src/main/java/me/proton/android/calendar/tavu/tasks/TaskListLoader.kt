package me.proton.android.calendar.tavu.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import me.proton.android.calendar.common.utils.isNotFound
import me.proton.android.calendar.data.api.ApiResponse
import me.proton.android.calendar.data.db.AppDatabase
import me.proton.android.calendar.data.entity.EventOccurrenceEntity
import me.proton.android.calendar.data.entity.key
import me.proton.android.calendar.data.entity.toEventEntity
import me.proton.android.calendar.data.entity.toEventEntityMetadata
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.EventDecryptor
import me.proton.android.calendar.domain.Logger
import me.proton.android.calendar.domain.api.CalendarsApi
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.EventKey
import me.proton.android.calendar.domain.model.filterVisibleCalendars
import me.proton.android.calendar.domain.usecase.GetEventWithCommentsUseCase
import me.proton.android.calendar.domain.usecase.UpdateEventOccurrencesUseCase
import me.proton.core.accountmanager.domain.AccountManager
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** TAVU: one row of the task list. */
data class TaskItem(
    val eventId: String,
    val calendarId: String,
    val occurrenceNumber: Int,
    val title: String,
    val done: Boolean,
    val start: ZonedDateTime,
    val isAllDay: Boolean,
    val isRecurring: Boolean
)

/**
 * TAVU: all tasks (see [TaskTitle]) of the visible calendars, regardless of their date.
 *
 * Titles are encrypted, so every stored event has to be decrypted to find the tasks; events known
 * not to be tasks are remembered until the app is closed. The app stores only the events of the
 * periods the user looked at; [fetchMissing] downloads the others.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class TaskListLoader @Inject constructor(
    private val accountManager: AccountManager,
    private val calendarsRepository: CalendarsRepository,
    private val calendarsApi: CalendarsApi,
    private val database: AppDatabase,
    private val eventDecryptor: EventDecryptor,
    private val getEventWithCommentsUseCase: GetEventWithCommentsUseCase,
    private val updateEventOccurrencesUseCase: UpdateEventOccurrencesUseCase,
    private val logger: Logger
) {
    /** [complete] is false while further stored events are being decrypted. */
    data class Tasks(val items: List<TaskItem>, val complete: Boolean)

    private val knownNonTasks = ConcurrentHashMap<EventKey, Long>()

    fun tasks(zoneId: ZoneId): Flow<Tasks> = flow {
        val userId = accountManager.getPrimaryUserId().firstOrNull() ?: return@flow
        emitAll(
            calendarsRepository.flowAllCalendars(userId.id)
                .map { it.filterVisibleCalendars() }
                .distinctUntilChanged()
                .flatMapLatest { calendars ->
                    eventDecryptor.setCalendars(calendars)
                    database.eventOccurrencesDao().tavuFlowAll(userId.id, calendars.map { it.id })
                        .distinctUntilChanged()
                        // not cancelled by changes: during the download they come faster than a pass takes
                        .conflate()
                        .decryptTasks(zoneId)
                }
        )
    }.flowOn(Dispatchers.Default)

    private fun Flow<List<EventOccurrenceEntity>>.decryptTasks(zoneId: ZoneId): Flow<Tasks> = flow {
        var shown = false
        collect { occurrences ->
            val items = mutableListOf<TaskItem>()
            // events without duration and all-day events first: that is how tasks are stored
            val chunks = occurrences.distinctBy { it.key }
                .sortedByDescending { it.fullDay == 1 || it.startTime == it.endTime }
                .chunked(CHUNK_SIZE)
            chunks.forEach { chunk ->
                items += coroutineScope { chunk.map { async { loadTask(it, zoneId) } }.awaitAll() }.filterNotNull()
                // partial results only on the first pass, so a later one does not shrink the list
                if (!shown) emit(Tasks(items.toList(), complete = false))
            }
            shown = true
            emit(Tasks(items.toList(), complete = true))
        }
    }

    private suspend fun loadTask(occurrence: EventOccurrenceEntity, zoneId: ZoneId): TaskItem? {
        if (knownNonTasks[occurrence.key] == occurrence.modifyTime) return null
        return try {
            val entity = database.eventsDao().selectEvent(occurrence.eventId, occurrence.calendarId) ?: return null
            val event = eventDecryptor.decrypt(entity) ?: return null
            if (event.decryptionStatus != Event.DecryptionStatus.Success) return null
            if (!TaskTitle.isTask(event.summary)) {
                // an outdated entity is checked again after its update
                if (entity.modifyTime >= occurrence.modifyTime) knownNonTasks[occurrence.key] = occurrence.modifyTime
                return null
            }
            if (event.isRecurring()) nextOccurrence(event, zoneId)
            else toItem(event, 0, event.getStart(zoneId.id), event.isAllDay(), isRecurring = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.e("TAVU task list: event could not be read", e)
            null
        }
    }

    /** Recurring tasks: one row for the next occurrence; nothing when the series is over. */
    private suspend fun nextOccurrence(event: Event, zoneId: ZoneId): TaskItem? {
        val today = LocalDate.now(zoneId)
        val siblings = calendarsRepository.selectEventEntitiesByUids(setOf(event.uid))[event.uid].orEmpty()
            .mapNotNull { eventDecryptor.decrypt(it) }
        return calendarsRepository.expandOccurrencesWithSingleEditsAndExDatesToUiEvents(
            originalEvent = event,
            eventsSharingUid = siblings,
            fromDate = today,
            toDate = today.plusDays(RECURRING_DAYS_AHEAD),
            timeZoneId = zoneId.id,
            userEmails = emptyList(),
            isFreeUser = false
        )
            // changed single occurrences are stored as events of their own and get their own row
            ?.filter { it.id == event.id }
            ?.minByOrNull { it.dateStart }
            ?.let { toItem(event, it.occurrenceNumber, it.dateStart, it.isAllDay, isRecurring = true) }
    }

    private fun toItem(event: Event, occurrenceNumber: Int, start: ZonedDateTime, isAllDay: Boolean, isRecurring: Boolean) =
        TaskItem(
            eventId = event.id,
            calendarId = event.calendar.id,
            occurrenceNumber = occurrenceNumber,
            title = TaskTitle.display(event.summary)?.takeIf { it.isNotBlank() } ?: "–",
            done = TaskTitle.isDone(event.summary),
            start = start,
            isAllDay = isAllDay,
            isRecurring = isRecurring
        )

    /**
     * Downloads the events that are not stored yet or stored in an old version, so tasks of any
     * date (and from other devices) are found. The first time that can be all events; what has been
     * downloaded is kept, so an interrupted download goes on where it stopped.
     *
     * @return false when something could not be downloaded.
     */
    suspend fun fetchMissing(): Boolean = withContext(Dispatchers.IO) {
        val userId = accountManager.getPrimaryUserId().firstOrNull() ?: return@withContext false
        val calendars = calendarsRepository.selectAllCalendars(userId.id).filterVisibleCalendars()
            .filter { it.allowEditEvents && !it.isSubscribed && !it.isHolidayCalendar }

        calendars.forEach { calendar ->
            val stored = database.eventOccurrencesDao().tavuSelectUpToDateEventIds(userId.id, calendar.id).toSet()
            var afterId: String? = null
            while (true) {
                val response = calendarsApi.getEventIdsForExport(userId, calendar.id, ID_PAGE_SIZE, afterId)
                if (response !is ApiResponse.Success) return@withContext false
                val ids = response.data.events
                if (ids.isEmpty()) break
                afterId = ids.last()

                ids.filterNot { it in stored }.chunked(PARALLEL_DOWNLOADS).forEach { chunk ->
                    val results = coroutineScope {
                        chunk.map { async { getEventWithCommentsUseCase.execute(userId, calendar.id, it) } }.awaitAll()
                    }
                    val events = results.mapNotNull { (it as? ApiResponse.Success)?.data?.event }
                    calendarsRepository.persistEvents(*events.map { it.toEventEntity() }.toTypedArray())
                    events.forEach { updateEventOccurrencesUseCase.execute(userId.id, it.toEventEntityMetadata()) }

                    // deleted in the meantime is fine; offline or refused: stop instead of failing for every event
                    val failed = results.any { it !is ApiResponse.Success && !(it is ApiResponse.Error && it.isNotFound()) }
                    if (failed) return@withContext false
                }
            }
        }
        true
    }

    private companion object {
        const val CHUNK_SIZE = 100
        const val ID_PAGE_SIZE = 200
        const val PARALLEL_DOWNLOADS = 5
        const val RECURRING_DAYS_AHEAD = 400L
    }
}
