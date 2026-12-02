package me.proton.android.calendar.tavu.tasks

import kotlinx.coroutines.flow.firstOrNull
import me.proton.android.calendar.common.utils.CalendarFeatureFlag
import me.proton.android.calendar.common.getUserSettingsEntity
import me.proton.android.calendar.common.utils.ICalUtilsImpl
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setDefaultTimeZone
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setEnd
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setEndTimeZone
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setStart
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setStartTimeZone
import me.proton.android.calendar.common.utils.ICalUtilsImpl.wrapInICalendar
import me.proton.android.calendar.data.db.AppDatabase
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.EventDecryptor
import me.proton.android.calendar.domain.Logger
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.EventKey
import me.proton.android.calendar.domain.usecase.HandleAlarmsUseCase
import me.proton.android.calendar.domain.usecase.HandleSaveUseCase
import me.proton.android.calendar.domain.usecase.TransformEventUseCase
import me.proton.android.calendar.domain.usecase.UseCase
import me.proton.core.accountmanager.domain.AccountManager
import me.proton.core.domain.entity.UserId
import me.proton.core.usersettings.domain.repository.UserSettingsRepository
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TAVU: creates and changes tasks. A task is a normal Proton event (see [TaskTitle]); saving goes
 * through Proton's own save use case, so encryption and sync work as for every event.
 *
 * A task with a time is an event without duration (end = start); a task without time is an
 * all-day event of one day.
 */
@Singleton
class TaskService @Inject constructor(
    private val accountManager: AccountManager,
    private val calendarsRepository: CalendarsRepository,
    private val userSettingsRepository: UserSettingsRepository,
    private val database: AppDatabase,
    private val eventDecryptor: EventDecryptor,
    private val transformEventUseCase: TransformEventUseCase,
    private val handleSaveUseCase: HandleSaveUseCase,
    private val handleAlarmsUseCase: HandleAlarmsUseCase,
    private val logger: Logger
) {

    data class TaskData(
        val title: String,
        val details: String?,
        val date: LocalDate,
        /** null = all-day task */
        val time: LocalTime?,
        val done: Boolean
    )

    /** Loads a task for the editor; null if the event is missing or not a task. */
    suspend fun load(eventId: String, calendarId: String): TaskData? {
        val event = loadEvent(eventId, calendarId) ?: return null
        if (!TaskTitle.isTask(event.summary)) return null
        val zoneId = event.taskZoneId()
        val start = event.getStart(zoneId)
        return TaskData(
            title = TaskTitle.display(event.summary).orEmpty(),
            details = event.description,
            date = start.toLocalDate(),
            time = if (event.isAllDay()) null else start.toLocalTime(),
            done = TaskTitle.isDone(event.summary)
        )
    }

    suspend fun create(task: TaskData): Boolean {
        val userId = primaryUserId() ?: return false
        val calendarId = calendarsRepository.getDefaultCalendarIdWithFallback(userId.id, allowShared = true) ?: return false
        val calendar = calendarsRepository.selectCalendar(calendarId) ?: return false
        val zoneId = calendarsRepository.selectCalendarUserSettings(userId.id)?.primaryTimezone ?: ZoneId.systemDefault().id

        val iCalendar = ICalUtilsImpl.createNewVEvent().wrapInICalendar()
        iCalendar.setDefaultTimeZone(zoneId)
        val event = Event.from(ICalUtilsImpl.generateOfflineEventId(), calendar, iCalendar, 0) ?: return false
        event.applyTask(task, zoneId)
        event.setDefaultAlarms()
        return save(userId, event, originalDbEvent = null, zoneId = zoneId, isCreate = true)
    }

    suspend fun update(eventId: String, calendarId: String, task: TaskData): Boolean {
        val userId = primaryUserId() ?: return false
        val dbEvent = loadEvent(eventId, calendarId) ?: return false
        val zoneId = dbEvent.taskZoneId()
        val event = Event.from(dbEvent)
        event.iCalendar.setDefaultTimeZone(zoneId)
        event.applyTask(task, zoneId)
        return save(userId, event, originalDbEvent = dbEvent, zoneId = zoneId, isCreate = false)
    }

    suspend fun setDone(eventId: String, calendarId: String, done: Boolean): Boolean {
        val task = load(eventId, calendarId) ?: return false
        return update(eventId, calendarId, task.copy(done = done))
    }

    private suspend fun save(userId: UserId, event: Event, originalDbEvent: Event?, zoneId: String, isCreate: Boolean): Boolean {
        val userSettings = userSettingsRepository.getUserSettingsEntity(userId, database)
        val result = handleSaveUseCase.handleSave(
            editOption = null,
            occurrenceNumber = 0,
            timeFormatIs24Hours = true,
            sendPreferences = emptyMap(),
            event = event,
            originalDbEvent = originalDbEvent,
            userSettings = userSettings,
            eventTimeZoneId = zoneId,
            userId = userId,
            rruleManuallyEdited = false,
            isCreate = isCreate,
            sendEmailUpdate = null
        )
        handleAlarmsUseCase.execute(userId)
        if (result !is UseCase.Result.Success<*>) logger.e("TAVU task save failed: $result")
        return result is UseCase.Result.Success<*>
    }

    /**
     * Writes title, details, date and time into the event, in the form the event form hands to
     * the save use case (all-day end date inclusive).
     */
    private fun Event.applyTask(task: TaskData, zoneId: String) {
        iCalEvent.setSummary(TaskTitle.encode(task.title, task.done))
        iCalEvent.setDescription(task.details?.takeIf { it.isNotBlank() })
        if (task.time == null) {
            iCalEvent.setStart(task.date)
            iCalEvent.setEnd(task.date)
        } else {
            iCalEvent.setStart(task.date, task.time, zoneId)
            iCalEvent.setEnd(task.date, task.time, zoneId)
            iCalendar.setStartTimeZone(zoneId)
            iCalendar.setEndTimeZone(zoneId)
        }
    }

    private fun Event.taskZoneId(): String =
        iCalendar.timezoneInfo?.getTimezone(iCalEvent.dateStart)?.timeZone?.id ?: ZoneId.systemDefault().id

    private suspend fun loadEvent(eventId: String, calendarId: String): Event? {
        val entity = calendarsRepository.selectEventEntity(EventKey(eventId, calendarId)) ?: return null
        return if (CalendarFeatureFlag.UseEventDecryptor.fallbackValue) eventDecryptor.decrypt(entity)
        else transformEventUseCase.execute(entity)
    }

    private suspend fun primaryUserId(): UserId? = accountManager.getPrimaryUserId().firstOrNull()
}
