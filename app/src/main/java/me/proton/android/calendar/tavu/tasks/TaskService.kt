package me.proton.android.calendar.tavu.tasks

import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import me.proton.android.calendar.R
import me.proton.android.calendar.domain.ResourceProvider
import me.proton.android.calendar.tavu.background.TavuBackground
import me.proton.android.calendar.common.getUserSettingsEntity
import me.proton.android.calendar.common.utils.CalendarFeatureFlag
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setDefaultTimeZone
import me.proton.android.calendar.common.utils.ICalUtilsImpl.setEnd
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
import me.proton.core.usersettings.domain.repository.UserSettingsRepository
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TAVU: marks a task (see [TaskTitle]) as done or open without opening the event form: only the
 * title changes ("✓ " added or removed). It prepares the event the same way the event form does
 * in edit mode (EventViewModel.initialiseExistingEvent) and saves it through Proton's own
 * [HandleSaveUseCase], so encryption and sync work as for every edit.
 *
 * Creating and editing tasks happens in Proton's event form (task mode).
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
    private val resourceProvider: ResourceProvider,
    private val logger: Logger
) {

    /**
     * Like [setDone], in [TavuBackground.scope]: the caller does not wait for the server; the
     * result ("Task completed" or the error) comes as a snackbar through [TavuBackground].
     * [onError] lets the caller take back what it already shows.
     */
    fun setDoneInBackground(eventId: String, calendarId: String, done: Boolean, onError: () -> Unit = {}) {
        TavuBackground.scope.launch {
            val error = runCatching { setDone(eventId, calendarId, done) }.getOrElse { it.message ?: it.toString() }
            if (error != null) onError()
            TavuBackground.post(
                TavuBackground.Message(
                    if (error == null) resourceProvider.provideString(if (done) R.string.tavu_task_completed else R.string.tavu_task_reopened)
                    else resourceProvider.provideString(R.string.tavu_task_save_error, error)
                )
            )
        }
    }

    /** @return null on success, otherwise an error text for the user. */
    suspend fun setDone(eventId: String, calendarId: String, done: Boolean): String? {
        val userId = accountManager.getPrimaryUserId().firstOrNull() ?: return "no user"
        val dbEvent = loadEvent(eventId, calendarId) ?: return "event not found"
        if (!TaskTitle.isTask(dbEvent.summary)) return "not a task"
        if (dbEvent.isRecurring()) return "recurring tasks are not supported yet"

        val zoneId = dbEvent.iCalendar.timezoneInfo?.getTimezone(dbEvent.iCalEvent.dateStart)?.timeZone?.id
            ?: calendarsRepository.selectCalendarUserSettings(userId.id)?.primaryTimezone
            ?: ZoneId.systemDefault().id

        // same preparation as the event form in edit mode
        val event = Event.from(dbEvent).apply {
            if (isAllDay()) iCalEvent.setEnd(getEnd(zoneId).toLocalDate().minusDays(1))
            iCalendar.setDefaultTimeZone(zoneId)
        }
        event.iCalEvent.setSummary(TaskTitle.encode(TaskTitle.display(dbEvent.summary).orEmpty(), done))

        val result = handleSaveUseCase.handleSave(
            editOption = null,
            occurrenceNumber = 0,
            timeFormatIs24Hours = true,
            sendPreferences = emptyMap(),
            event = event,
            originalDbEvent = dbEvent,
            userSettings = userSettingsRepository.getUserSettingsEntity(userId, database),
            eventTimeZoneId = zoneId,
            userId = userId,
            rruleManuallyEdited = false,
            isCreate = false,
            sendEmailUpdate = null
        )
        handleAlarmsUseCase.execute(userId)

        return when (result) {
            is UseCase.Result.Success<*> -> null
            is UseCase.Result.Error -> {
                logger.e("TAVU task done/open failed: ${result.message} (${result.error})")
                result.userErrorMessage ?: result.message
            }
            is UseCase.Result.InvalidParams -> {
                logger.e("TAVU task done/open failed: ${result.message}")
                result.userErrorMessage ?: result.message
            }
        }
    }

    private suspend fun loadEvent(eventId: String, calendarId: String): Event? {
        val entity = calendarsRepository.selectEventEntity(EventKey(eventId, calendarId)) ?: return null
        return if (CalendarFeatureFlag.UseEventDecryptor.fallbackValue) eventDecryptor.decrypt(entity)
        else transformEventUseCase.execute(entity)
    }
}
