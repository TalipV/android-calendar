package me.proton.android.calendar.tavu.templates

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * TAVU: a named event template: everything of an event except its date. Names may contain "/" to put
 * templates into folders ("Work/Meetings/Daily").
 *
 * @param startTime "HH:mm", or null to start like a new event (time of the selected day)
 * @param endTime "HH:mm", or null to end after the calendar's default event length
 * @param allDayDays number of days of an all-day event
 * @param sourceStart ISO start of the event the template was made from, to move its recurrence
 *   rule (weekdays) to the new date
 * @param ics VEVENT with the recurrence rule, the notifications and the participants
 */
data class EventTemplate(
    val name: String,
    val title: String?,
    val description: String?,
    val location: String?,
    val calendarId: String?,
    val color: String?,
    val allDay: Boolean,
    val startTime: String?,
    val timeZoneId: String?,
    val endTime: String?,
    val allDayDays: Long,
    val sourceStart: String?,
    val ics: String?
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("title", title)
        put("description", description)
        put("location", location)
        put("calendarId", calendarId)
        put("color", color)
        put("allDay", allDay)
        put("startTime", startTime)
        put("timeZoneId", timeZoneId)
        put("endTime", endTime)
        put("allDayDays", allDayDays)
        put("sourceStart", sourceStart)
        put("ics", ics)
    }

    companion object {

        fun fromJson(json: JSONObject) = EventTemplate(
            name = json.optString("name"),
            title = json.optStringOrNull("title"),
            description = json.optStringOrNull("description"),
            location = json.optStringOrNull("location"),
            calendarId = json.optStringOrNull("calendarId"),
            color = json.optStringOrNull("color"),
            allDay = json.optBoolean("allDay", false),
            startTime = json.optStringOrNull("startTime"),
            timeZoneId = json.optStringOrNull("timeZoneId"),
            endTime = json.optStringOrNull("endTime") ?: oldEndTime(json),
            allDayDays = json.optLong("allDayDays", 1),
            sourceStart = json.optStringOrNull("sourceStart"),
            ics = json.optStringOrNull("ics")
        )

        /** The template as a URL-safe text (Base64 of its JSON), to pass it to the template editor. */
        fun encode(template: EventTemplate): String =
            Base64.encodeToString(template.toJson().toString().toByteArray(), BASE64_FLAGS)

        fun decode(text: String): EventTemplate? =
            runCatching { fromJson(JSONObject(String(Base64.decode(text, BASE64_FLAGS)))) }.getOrNull()

        private const val BASE64_FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

        /** "a / b//c " → "a/b/c"; empty when nothing is left. */
        fun normaliseName(name: String): String =
            name.split("/").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")

        /** Templates of 2.34.2.20 / .21 stored a duration instead of the end time. */
        private fun oldEndTime(json: JSONObject): String? {
            val start = json.optStringOrNull("startTime") ?: return null
            if (!json.has("durationMinutes")) return null
            return runCatching { java.time.LocalTime.parse(start).plusMinutes(json.getLong("durationMinutes")).toString() }.getOrNull()
        }

        private fun JSONObject.optStringOrNull(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    }
}

/** TAVU: the templates, stored only on this device (export / import as a file in the settings). */
object EventTemplateStore {

    private const val PREFERENCES = "tavu_event_templates"
    private const val KEY = "templates"
    private const val FILE_FORMAT = "proton-calendar-tavu-templates"

    fun all(context: Context): List<EventTemplate> {
        val text = preferences(context).getString(KEY, null) ?: return emptyList()
        return runCatching { parseArray(JSONArray(text)) }.getOrDefault(emptyList())
            .sortedBy { it.name.lowercase() }
    }

    fun find(context: Context, name: String): EventTemplate? = all(context).firstOrNull { it.name == name }

    /** Adds the template or replaces the one with the same name. */
    fun save(context: Context, template: EventTemplate) =
        write(context, all(context).filter { it.name != template.name } + template)

    fun delete(context: Context, name: String) = write(context, all(context).filter { it.name != name })

    fun rename(context: Context, oldName: String, newName: String) {
        val template = find(context, oldName) ?: return
        write(context, all(context).filter { it.name != oldName && it.name != newName } + template.copy(name = newName))
    }

    fun export(context: Context): String = JSONObject()
        .put("format", FILE_FORMAT)
        .put("version", 1)
        .put("templates", JSONArray(all(context).map { it.toJson() }))
        .toString(2)

    /** Adds the templates of the file; those with the same name are replaced. @return how many, null for a wrong file. */
    fun import(context: Context, text: String): Int? {
        val imported = runCatching {
            val json = JSONObject(text)
            if (json.optString("format") != FILE_FORMAT) return null
            parseArray(json.getJSONArray("templates"))
        }.getOrNull() ?: return null
        val names = imported.map { it.name }.toSet()
        write(context, all(context).filter { it.name !in names } + imported)
        return imported.size
    }

    private fun parseArray(array: JSONArray): List<EventTemplate> =
        (0 until array.length()).map { EventTemplate.fromJson(array.getJSONObject(it)) }
            .filter { it.name.isNotEmpty() }

    private fun write(context: Context, templates: List<EventTemplate>) {
        preferences(context).edit().putString(KEY, JSONArray(templates.map { it.toJson() }).toString()).apply()
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
