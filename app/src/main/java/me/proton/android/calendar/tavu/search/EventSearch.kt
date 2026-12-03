package me.proton.android.calendar.tavu.search

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.map
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import me.proton.android.calendar.common.worker.FetchCalendarsWorker
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.EventDecryptor
import me.proton.android.calendar.domain.Logger
import me.proton.android.calendar.domain.ValueKey
import me.proton.android.calendar.domain.ValueSet
import me.proton.android.calendar.domain.ValueStoreProvider
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.UiEvent
import me.proton.android.calendar.domain.model.filterVisibleCalendars
import me.proton.core.accountmanager.domain.AccountManager
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TAVU: event search. Uses upstream's (disabled) encrypted search index and the worker that
 * downloads all events into it; only the screen and the start of the download are our own.
 */
@Singleton
class EventSearch @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accountManager: AccountManager,
    private val calendarsRepository: CalendarsRepository,
    private val eventDecryptor: EventDecryptor,
    private val valueStoreProvider: ValueStoreProvider,
    private val workManager: WorkManager,
    private val logger: Logger
) {
    /** State of the download of all events; null if there is none. */
    val download: LiveData<WorkInfo?> =
        workManager.getWorkInfosForUniqueWorkLiveData(FetchCalendarsWorker.UNIQUE_WORK_NAME).map { it.firstOrNull() }

    /**
     * Starts or resumes the download. After a complete one: new events at most every
     * [NEW_EVENTS_INTERVAL_MS], everything again (changed events) every [FULL_INTERVAL_MS].
     */
    suspend fun startDownload() = withContext(Dispatchers.IO) {
        val userId = accountManager.getPrimaryUserId().firstOrNull()?.id ?: return@withContext
        val store = valueStoreProvider.provideValueStore(userId)
        val preferences = context.getSharedPreferences("tavu_search", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val state = workManager.getWorkInfosForUniqueWork(FetchCalendarsWorker.UNIQUE_WORK_NAME).get().firstOrNull()?.state
        if (state == WorkInfo.State.RUNNING) return@withContext

        // false after signing out, too: that clears the store and the index
        val enabled = store.getBoolean(ValueKey.SEARCH_ENABLED) == true
        val fullAge = now - preferences.getLong(KEY_FULL + userId, 0)
        if (!enabled || fullAge !in 0 until FULL_INTERVAL_MS) {
            store.removeKeySet(ValueSet.FETCHING_CALENDAR_LAST_EVENT_ID)
            store.removeKeySet(ValueSet.FETCHING_CALENDAR_TOTAL_DOWNLOADED_COUNT)
            preferences.edit().putLong(KEY_FULL + userId, now).apply()
        } else {
            val incomplete = state != null && state != WorkInfo.State.SUCCEEDED
            val age = now - preferences.getLong(KEY_START + userId, 0)
            if (!incomplete && age in 0 until NEW_EVENTS_INTERVAL_MS) return@withContext
        }

        // set before the work starts, events are indexed only while it is set
        store.putBoolean(ValueKey.SEARCH_ENABLED, true)
        preferences.edit().putLong(KEY_START + userId, now).apply()
        val request = OneTimeWorkRequest.Builder(FetchCalendarsWorker::class.java)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(FetchCalendarsWorker.UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /** Matching events of the visible calendars, again after every change of the index; null on errors. */
    fun search(term: String, zoneId: ZoneId, userEmails: List<String>, isFreeUser: Boolean): Flow<List<UiEvent>?> = flow {
        val userId = accountManager.getPrimaryUserId().firstOrNull()?.id ?: return@flow
        // not cancelled by changes: during the download they come faster than a pass takes
        calendarsRepository.getSearchEvents(userId, term).conflate().collect { result ->
            when (result) {
                is CalendarsRepository.GetEventsResult.Exception -> {
                    logger.e("TAVU search failed", result.throwable)
                    emit(null)
                }
                is CalendarsRepository.GetEventsResult.Success -> {
                    val visible = calendarsRepository.selectAllCalendars(userId).filterVisibleCalendars().map { it.id }.toSet()
                    emit(
                        result.events.filter { it.calendar.id in visible }
                            .flatMap { toUiEvents(it, zoneId, userEmails, isFreeUser) }
                            .distinctBy { Triple(it.id, it.calendarId, it.occurrenceNumber) }
                    )
                }
                else -> Unit
            }
        }
    }.flowOn(Dispatchers.Default)

    private suspend fun toUiEvents(event: Event, zoneId: ZoneId, userEmails: List<String>, isFreeUser: Boolean): List<UiEvent> {
        if (!event.isRecurring()) return listOf(event.toUiEvent(userEmails, zoneId.id, isFreeUser))
        val today = LocalDate.now(zoneId)
        val siblings = calendarsRepository.selectEventEntitiesByUids(setOf(event.uid))[event.uid].orEmpty()
            .mapNotNull { eventDecryptor.decrypt(it) }
        return calendarsRepository.expandOccurrencesWithSingleEditsAndExDatesToUiEvents(
            originalEvent = event,
            eventsSharingUid = siblings,
            fromDate = today.minusYears(RECURRING_YEARS_BACK),
            toDate = today.plusYears(RECURRING_YEARS_AHEAD),
            timeZoneId = zoneId.id,
            userEmails = userEmails,
            isFreeUser = isFreeUser
        )
            // changed single occurrences are found as events of their own
            ?.filter { it.id == event.id }
            .orEmpty()
    }

    private companion object {
        const val KEY_START = "start_"
        const val KEY_FULL = "full_"
        const val NEW_EVENTS_INTERVAL_MS = 3 * 60 * 60 * 1000L
        const val FULL_INTERVAL_MS = 7 * 24 * 60 * 60 * 1000L
        const val RECURRING_YEARS_BACK = 1L
        const val RECURRING_YEARS_AHEAD = 2L
    }
}
