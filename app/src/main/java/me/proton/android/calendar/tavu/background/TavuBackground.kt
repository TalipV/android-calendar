package me.proton.android.calendar.tavu.background

import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * TAVU: saving and deleting events continue in the background after the form / details are
 * closed (like Google Calendar), instead of showing a loading state until the server answered.
 *
 * - [scope] outlives fragments (main dispatcher, like the fragment scopes the upstream code ran in).
 * - [messages] carries the result ("Saved", error with "Reopen") to MainActivity, which shows it
 *   as a snackbar, because the screen that started the work is gone by then.
 */
object TavuBackground {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** [reopenUri]: deep link of the snackbar action (reopen the form with the unsaved input). */
    data class Message(
        val text: String,
        val actionLabel: String? = null,
        val reopenUri: Uri? = null
    )

    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 8)
    val messages: SharedFlow<Message> = _messages

    fun post(message: Message) {
        _messages.tryEmit(message)
    }
}
