package me.proton.android.calendar.tavu.tasks

/**
 * TAVU: tasks (like Google Calendar's tasks) are stored as normal Proton events. Their title
 * marks them, so every device and Proton's own apps keep them:
 *
 * - open task: `MARKER + title` (the marker is invisible, Proton's apps show just the title)
 * - done task: `MARKER + "✓ " + title` (Proton's apps show "✓ title")
 *
 * This app recognizes the marker, hides it and the "✓ ", and shows tasks with a check circle.
 */
object TaskTitle {

    /** U+2063 INVISIBLE SEPARATOR: not drawn, not whitespace, so trimming keeps it. */
    const val MARKER = "⁣"
    private const val DONE_PREFIX = "✓ "

    fun isTask(summary: String?): Boolean = summary?.startsWith(MARKER) == true

    fun isDone(summary: String?): Boolean =
        summary != null && isTask(summary) && summary.removePrefix(MARKER).startsWith(DONE_PREFIX)

    /** Title without marker and "✓ "; other titles unchanged. */
    fun display(summary: String?): String? =
        if (summary == null || !isTask(summary)) summary
        else summary.removePrefix(MARKER).removePrefix(DONE_PREFIX)

    /** Stored title of a task. */
    fun encode(title: String, done: Boolean): String =
        MARKER + (if (done) DONE_PREFIX else "") + title.trim()
}
