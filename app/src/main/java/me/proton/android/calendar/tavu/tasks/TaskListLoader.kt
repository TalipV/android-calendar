package me.proton.android.calendar.tavu.tasks

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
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
import me.proton.android.calendar.common.FETCH_EVENTS_MAX_DAYS_WINDOW
import me.proton.android.calendar.data.api.ApiResponse
import me.proton.android.calendar.data.db.AppDatabase
import me.proton.android.calendar.data.entity.EventEntityMetadata
import me.proton.android.calendar.data.entity.EventOccurrenceEntity
import me.proton.android.calendar.data.entity.key
import me.proton.android.calendar.data.entity.toEventEntity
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
import me.proton.core.domain.entity.UserId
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
 * TAVU: all tasks (see [TaskTitle]) of the visible calendars that are stored on the device.
 *
 * Titles are encrypted, so every stored event has to be decrypted to find the tasks; events known
 * not to be tasks are remembered until the app is closed. The app stores only the events of the
 * periods the user looked at; [fetchMissing] downloads those of the last months and the next years.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class TaskListLoader @Inject constructor(
    @ApplicationContext private val context: Context,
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
     * Downloads events from [MONTHS_BACK] months ago to [YEARS_AHEAD] years ahead that can be tasks
     * and are not stored yet or stored in an old version. Only in the default calendar and in
     * [taskCalendarIds] (the calendars that have tasks already); at most once per
     * [FETCH_INTERVAL_MS]. After an error the next call goes on where it stopped.
     *
     * @return null on success, otherwise an error text.
     */
    suspend fun fetchMissing(zoneId: ZoneId, taskCalendarIds: Set<String>): String? = withContext(Dispatchers.IO) {
        val userId = accountManager.getPrimaryUserId().firstOrNull() ?: return@withContext "no user"
        val defaultCalendarId = calendarsRepository.getDefaultCalendarIdWithFallback(userId.id, allowShared = false)
        val calendars = calendarsRepository.selectAllCalendars(userId.id).filterVisibleCalendars()
            .filter { it.allowEditEvents && !it.isSubscribed && !it.isHolidayCalendar }
            .filter { it.id == defaultCalendarId || it.id in taskCalendarIds }
        val preferences = context.getSharedPreferences("tavu_task_list", Context.MODE_PRIVATE)
        val today = LocalDate.now(zoneId)

        calendars.forEach { calendar ->
            val fetchedKey = "fetched_${userId.id}_${calendar.id}"
            val resumeKey = "resume_${userId.id}_${calendar.id}"
            val age = System.currentTimeMillis() - preferences.getLong(fetchedKey, 0)
            if (age in 0 until FETCH_INTERVAL_MS) return@forEach

            val firstDay = today.minusMonths(MONTHS_BACK)
            val lastDay = today.plusYears(YEARS_AHEAD)
            var from = preferences.getString(resumeKey, null)?.let { LocalDate.parse(it) }
                ?.takeIf { !it.isBefore(firstDay) } ?: firstDay
            while (!from.isAfter(lastDay)) {
                val windowStart = from
                // tasks begin in the window they belong to, so the other types are not needed
                val metadata = coroutineScope {
                    TYPES_INSIDE_WINDOW.map { async { fetchMetadata(userId, calendar.id, windowStart, zoneId, it) } }.awaitAll()
                }
                if (metadata.any { it == null }) return@withContext lastError
                metadata.filterNotNull().flatten()
                    // how tasks are stored; recurring ones too
                    .filter { it.fullDay == 1 || it.startTime == it.endTime }
                    .distinctBy { it.id }
                    .chunked(PARALLEL_DOWNLOADS).forEach { events ->
                        coroutineScope { events.map { async { store(userId, it) } }.awaitAll() }
                    }
                from = from.plusDays(FETCH_EVENTS_MAX_DAYS_WINDOW.toLong())
                preferences.edit().putString(resumeKey, from.toString()).apply()
            }
            preferences.edit().remove(resumeKey).putLong(fetchedKey, System.currentTimeMillis()).apply()
        }
        null
    }

    private var lastError: String? = null

    private fun describe(response: ApiResponse<*>): String = when (response) {
        is ApiResponse.Error -> "HTTP ${response.httpCode}, ${response.errorCode}: ${response.error}"
        is ApiResponse.Exception -> response.exception.toString()
        else -> "unknown"
    }.also {
        lastError = it
        logger.e("TAVU task list: request failed: $it")
    }

    /** @return null when the request failed. */
    private suspend fun fetchMetadata(
        userId: UserId,
        calendarId: String,
        from: LocalDate,
        zoneId: ZoneId,
        type: Int
    ): List<EventEntityMetadata>? {
        val result = mutableListOf<EventEntityMetadata>()
        var page = 0
        while (true) {
            val response = calendarsApi.getEventsMetadata(
                userId,
                calendarId,
                from.atStartOfDay(zoneId).toEpochSecond(),
                from.plusDays(FETCH_EVENTS_MAX_DAYS_WINDOW.toLong()).atStartOfDay(zoneId).toEpochSecond(),
                zoneId.id,
                type,
                page++,
                pageSize = METADATA_PAGE_SIZE
            )
            if (response !is ApiResponse.Success) {
                describe(response)
                return null
            }
            result += response.data.events
            if (response.data.more != 1) return result
        }
    }

    /** A single event that cannot be loaded is logged and skipped. */
    private suspend fun store(userId: UserId, metadata: EventEntityMetadata) = try {
        val upToDate = database.eventsDao()
            .hasEventWithHigherOrEqualModifyTime(metadata.id, metadata.calendarId, metadata.modifyTime)
        val response = if (upToDate) null else getEventWithCommentsUseCase.execute(userId, metadata.calendarId, metadata.id)
        if (response is ApiResponse.Success) calendarsRepository.persistEvents(response.data.event.toEventEntity())
        if (response == null || response is ApiResponse.Success) updateEventOccurrencesUseCase.execute(userId.id, metadata)
        else describe(response)
        Unit
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.e("TAVU task list: event could not be stored", e)
    }

    private companion object {
        const val CHUNK_SIZE = 100
        const val METADATA_PAGE_SIZE = 64
        const val MONTHS_BACK = 6L
        const val YEARS_AHEAD = 5L
        const val FETCH_INTERVAL_MS = 3 * 60 * 60 * 1000L

        // API types of timed / all-day events that begin in the window
        val TYPES_INSIDE_WINDOW = listOf(0, 2)
        const val PARALLEL_DOWNLOADS = 3
        const val RECURRING_DAYS_AHEAD = 400L
    }
}
