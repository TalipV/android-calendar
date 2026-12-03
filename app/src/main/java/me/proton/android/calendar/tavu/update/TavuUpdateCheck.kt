package me.proton.android.calendar.tavu.update

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import me.proton.android.calendar.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * TAVU: whenever the main screen comes to the front, looks in the background for a newer version in
 * our GitHub release. If there is one, a dialog locks the app until it is muted or updated.
 *
 * The same file is in all TAVU apps (only package, REPOSITORY and MAIN_ACTIVITY differ). It is a
 * content provider because Android starts those on its own, so upstream's code stays untouched.
 */
class TavuUpdateCheck : ContentProvider(), Application.ActivityLifecycleCallbacks {

    private val mainThread = Handler(Looper.getMainLooper())
    private var resumedActivity: Activity? = null
    private var dialog: AlertDialog? = null
    private var dialogActivity: Activity? = null
    private var isChecking = false
    private var lastCheck = 0L

    override fun onCreate(): Boolean {
        (context?.applicationContext as? Application)?.registerActivityLifecycleCallbacks(this)
        return true
    }

    override fun onActivityResumed(activity: Activity) {
        // only the main screen: the dialog must not block e.g. autofill or sign-in windows
        if (activity.javaClass.name != MAIN_ACTIVITY) return
        resumedActivity = activity
        showDialogIfNeeded()
        checkInBackground(activity.applicationContext)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumedActivity === activity) resumedActivity = null
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (dialogActivity === activity) closeDialog()
    }

    private fun checkInBackground(context: Context) {
        val now = System.currentTimeMillis()
        // GitHub allows 60 requests per hour and IP address, for all our apps together
        if (isChecking || now - lastCheck in 0 until MIN_CHECK_INTERVAL_MS) return
        isChecking = true
        thread(name = "tavu-update-check", isDaemon = true) {
            val version = try {
                loadReleasedVersion()
            } catch (e: Exception) {
                // offline etc.: never a reason to disturb the user
                Log.w(TAG, "update check failed: $e")
                null
            }
            mainThread.post {
                isChecking = false
                if (version != null) {
                    lastCheck = now
                    preferences(context).edit().putString(KEY_RELEASED_VERSION, version).apply()
                    showDialogIfNeeded()
                }
            }
        }
    }

    /** @return the version in the release's title ("TAVU 1.2.3.4 (build 5, ...)"), null without an APK. */
    private fun loadReleasedVersion(): String? {
        val connection = URL("https://api.github.com/repos/$REPOSITORY/releases/tags/latest").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "TAVU-update-check")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "update check failed: HTTP ${connection.responseCode}")
                return null
            }
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (release.getJSONArray("assets").length() == 0) return null
            return Regex("""TAVU (\d+(?:\.\d+)+)""").find(release.getString("name"))?.groupValues?.get(1)
        } finally {
            connection.disconnect()
        }
    }

    private fun showDialogIfNeeded() {
        val activity = resumedActivity ?: return
        val preferences = preferences(activity)
        val released = preferences.getString(KEY_RELEASED_VERSION, null) ?: return
        val installed = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
        val mutedFor = preferences.getLong(KEY_MUTED_UNTIL, 0) - System.currentTimeMillis()
        // a mute further away than possible means that the clock was changed
        if (!isNewer(released, installed) || mutedFor in 1..MUTE_MS) {
            closeDialog()
            return
        }
        if (dialog?.isShowing == true && dialogActivity === activity) return
        closeDialog()

        val isNight = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val theme = if (isNight) android.R.style.Theme_DeviceDefault_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        val newDialog = AlertDialog.Builder(activity, theme)
            .setTitle(R.string.tavu_update_title)
            .setMessage(activity.getString(R.string.tavu_update_message, installed, released))
            .setPositiveButton(R.string.tavu_update_open, null)
            .setNegativeButton(R.string.tavu_update_mute) { _, _ ->
                preferences.edit().putLong(KEY_MUTED_UNTIL, System.currentTimeMillis() + MUTE_MS).apply()
                closeDialog()
            }
            .setCancelable(false)
            .create()
        newDialog.show()
        // set after show(), so opening the page does not close the dialog
        newDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPOSITORY/releases/tag/latest")))
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "no browser: $e")
            }
        }
        dialog = newDialog
        dialogActivity = activity
    }

    private fun closeDialog() {
        dialog?.dismiss()
        dialog = null
        dialogActivity = null
    }

    private fun isNewer(released: String, installed: String): Boolean {
        val new = released.toNumbers()
        val old = installed.toNumbers()
        for (i in 0 until maxOf(new.size, old.size)) {
            val difference = new.getOrElse(i) { 0 } - old.getOrElse(i) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }

    private fun String.toNumbers(): List<Int> =
        Regex("""^\d+(?:\.\d+)*""").find(this)?.value?.split(".")?.map { it.toIntOrNull() ?: 0 }.orEmpty()

    private fun preferences(context: Context) = context.getSharedPreferences("tavu_update", Context.MODE_PRIVATE)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    // not used as a content provider
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private companion object {
        const val TAG = "TavuUpdateCheck"
        const val REPOSITORY = "TalipV/android-calendar"
        const val MAIN_ACTIVITY = "me.proton.android.calendar.presentation.main.MainActivity"
        const val KEY_RELEASED_VERSION = "released_version"
        const val KEY_MUTED_UNTIL = "muted_until"
        const val MUTE_MS = 3 * 60 * 60 * 1000L
        const val MIN_CHECK_INTERVAL_MS = 5 * 60 * 1000L
        const val TIMEOUT_MS = 15_000
    }
}
