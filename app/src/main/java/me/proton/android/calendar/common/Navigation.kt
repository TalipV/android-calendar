package me.proton.android.calendar.common

import android.net.Uri
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object Navigation {

    object Deeplink {
        fun toRoot() = Uri.parse("proton-calendar://protonmail.com/root")!!
        fun toMonth(selectedDate: LocalDate? = null): Uri {
            return Uri.parse(
                "proton-calendar://protonmail.com/month" +
                        if (selectedDate != null) "/details?date=${selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)}"
                        else "")
        }
        fun toLogin() = Uri.parse("proton-calendar://protonmail.com/login")
        fun toEventDetails(eventId: String, calendarId: String, occurrenceNumber: Int? = 0) = Uri.parse("proton-calendar://protonmail.com/event/details?eventId=$eventId&calendarId=$calendarId&occurrenceNumber=${occurrenceNumber}")
        fun toMainActivityWithEventId(eventId: String, calendarId: String, occurrenceNumber: Int? = 0) = Uri.parse("proton-calendar://protonmail.com/main?eventId=$eventId&calendarId=$calendarId&occurrenceNumber=${occurrenceNumber}")
        fun toEventEdit(eventId: String? = null, calendarId: String? = null, occurrenceNumber: Int? = 0) = Uri.parse("proton-calendar://protonmail.com/event/edit?eventId=$eventId&calendarId=$calendarId&occurrenceNumber=${occurrenceNumber}")
        fun toEventEditPersonal(eventId: String? = null, calendarId: String? = null, occurrenceNumber: Int? = 0) = Uri.parse("proton-calendar://protonmail.com/event/editPersonal?eventId=$eventId&calendarId=$calendarId&occurrenceNumber=${occurrenceNumber}")
        fun toEventCreate(
            initStartDate: LocalDate,
            initStartTime: LocalTime? = null
        ) = Uri.parse("proton-calendar://protonmail.com/event/create?initStartDate=${initStartDate}${if (initStartTime != null) "&initStartTime=${initStartTime}" else ""}")
        fun toEventCreatePrefill(
            userId: String,
            startMillis: Long,
            endMillis: Long,
            timeZoneId: String,
            allDay: Boolean,
            title: String,
            description: String,
            location: String,
            rRule: String
        ) = Uri.parse("proton-calendar://protonmail.com/event/create?prefill=true&userId=$userId&startMillis=$startMillis&endMillis=$endMillis&timeZoneId=$timeZoneId&allDay=$allDay&title=$title&description=$description&location=$location&rRule=$rRule")
        // TAVU: event form with the input of a failed background save ("Reopen")
        fun toTavuRestore(eventId: String?, calendarId: String?, occurrenceNumber: Int): Uri {
            val params = listOfNotNull(
                eventId?.let { "eventId=$it" },
                calendarId?.let { "calendarId=$it" },
                "occurrenceNumber=$occurrenceNumber",
                "tavuRestore=true"
            )
            return Uri.parse("proton-calendar://protonmail.com/event/tavuRestore?" + params.joinToString("&"))
        }
        // TAVU: screen of all tasks
        fun toTavuTasks() = Uri.parse("proton-calendar://protonmail.com/tavu/tasks")
        // TAVU: screen of the open tasks of earlier days
        fun toTavuPendingTasks() = Uri.parse("proton-calendar://protonmail.com/tavu/pendingTasks")
        // TAVU: event form in task mode for a new task
        fun toTaskCreate(initStartDate: LocalDate, initStartTime: LocalTime) =
            Uri.parse("proton-calendar://protonmail.com/event/createTask?initStartDate=$initStartDate&initStartTime=$initStartTime&tavuTask=true")
        // TAVU: new event from a template (the name is looked up in EventTemplateStore)
        fun toEventFromTemplate(initStartDate: LocalDate, initStartTime: LocalTime, templateName: String) =
            Uri.parse("proton-calendar://protonmail.com/event/createFromTemplate?initStartDate=$initStartDate&initStartTime=$initStartTime&tavuTemplateName=${Uri.encode(templateName)}")
        // TAVU: page "Event templates" of the settings
        fun toTavuTemplates() = Uri.parse("proton-calendar://protonmail.com/tavu/templates")
        // TAVU: the event form as template editor: a stored template, a new one from form data, or from an event
        fun toTemplateEdit(templateName: String) =
            Uri.parse("proton-calendar://protonmail.com/event/template?tavuTemplateEdit=${Uri.encode(templateName)}")
        fun toTemplateDraft(encodedTemplate: String) =
            Uri.parse("proton-calendar://protonmail.com/event/templateDraft?tavuTemplateDraft=$encodedTemplate")
        fun toEventAsTemplate(eventId: String, calendarId: String, occurrenceNumber: Int? = 0) =
            Uri.parse("proton-calendar://protonmail.com/event/duplicateAsTemplate?duplicateEventId=$eventId&duplicateCalendarId=$calendarId&duplicateOccurrenceNumber=${occurrenceNumber ?: 0}&tavuAsTemplate=true")
        // TAVU: event form prefilled with a copy of an existing event
        fun toEventDuplicate(eventId: String, calendarId: String, occurrenceNumber: Int? = 0) = Uri.parse("proton-calendar://protonmail.com/event/duplicate?duplicateEventId=$eventId&duplicateCalendarId=$calendarId&duplicateOccurrenceNumber=${occurrenceNumber ?: 0}")
        fun toImportAssistant(code: String) = Uri.parse("proton-calendar://protonmail.com/import?code=$code")
    }

}

fun Uri.isDeeplinkToEventCreate() =
    (this.pathSegments.indexOf("event") == 0 && this.pathSegments.indexOf("create") == 1
        && this.queryParameterNames.contains("initStartDate") && this.queryParameterNames.contains("initStartTime"))
