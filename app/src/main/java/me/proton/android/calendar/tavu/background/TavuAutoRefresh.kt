package me.proton.android.calendar.tavu.background

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.firstOrNull
import me.proton.core.accountmanager.domain.AccountManager
import me.proton.core.eventmanager.domain.EventListener
import me.proton.core.eventmanager.domain.EventManagerProvider

/**
 * TAVU: fetches changes made elsewhere (e.g. an event added in the browser) right away: when the app
 * comes to the front and every [INTERVAL_MILLIS] while it is visible (MainActivity). It asks the
 * calendar event loops to look for new server events now instead of waiting for their own schedule.
 */
@Singleton
class TavuAutoRefresh @Inject constructor(
    private val eventManagerProvider: EventManagerProvider,
    private val accountManager: AccountManager
) {

    suspend fun refresh() {
        val userId = accountManager.getPrimaryUserId().firstOrNull() ?: return
        runCatching {
            eventManagerProvider.getAll(userId)
                .filter { it.config.listenerType == EventListener.Type.Calendar }
                .forEach { manager -> runCatching { manager.process() } }
        }
    }

    companion object {
        const val INTERVAL_MILLIS = 60_000L
    }
}
