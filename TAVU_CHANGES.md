# Changes against upstream Proton Calendar

This file lists every place where this fork (Proton Calendar TAVU) differs from the original
Proton Calendar for Android. Keep it complete: every change to upstream files or new file is
recorded here in the same commit. In the code, our changes are marked with `TAVU:` comments, so
`git grep -n "TAVU"` finds them.

## Upstream base

| | |
|---|---|
| Upstream repository | https://github.com/ProtonMail/android-calendar |
| Base branch | `release/2.34.2` |
| Base commit | `113b3df2` (2026-11-16, "Merge branch 'fix/CALAND-3322-canada-windows-timezones' into 'develop'") |
| Upstream version | 2.34.2 (versionCode 361) |

Full diff against upstream: `git diff 113b3df2 main`.

When a new upstream release is merged, update this table and check every entry below against
the new upstream code.

## 1. Own app identity (installs next to the original app)

**`app/build.gradle.kts`**
- Flavor `prod`: `applicationIdSuffix = ".tavu"` → package `me.proton.android.calendar.tavu`.
  `namespace` stays `me.proton.android.calendar` (R/BuildConfig classes keep their package).
- Flavor `prod`: `app_name` is `"Proton Calendar TAVU"` instead of `"Proton Calendar"`.
- Provider authorities in the manifests use `${applicationId}`, so they follow the suffix
  without changes.

Known consequence: Firebase push is bound to the original package ID; push notifications
probably do not work (not looked at yet).

## 2. Versioning

**`app/build.gradle.kts`**
- `Config.tavuVersion` (new): our own counter. `Config.tavuVersionName` (new) =
  `"$versionName.$tavuVersion"`, e.g. `2.34.2.2`.
- `defaultConfig.versionName = Config.tavuVersionName` (upstream: `Config.versionName`).
- `defaultConfig.versionCode`: with the Gradle property `tavuBuildNumber` (set by CI to the run
  number) it is `Config.versionCode * 1000 + tavuBuildNumber`; without it, the upstream value.
  The upstream part stays in front because the app compares its versionCode with release
  constants (`SEARCH_VERSION_CODE` etc. in `common/Constants.kt`).
- New BuildConfig field `UPSTREAM_VERSION_NAME` = `Config.versionName` (the plain upstream
  version).

**`data/api/CalendarApiClient.kt`**
- `appVersionHeader` (API header `x-pm-appversion`) and `userAgent` use
  `BuildConfig.UPSTREAM_VERSION_NAME` instead of `BuildConfig.VERSION_NAME`, because Proton's
  API knows only upstream versions.

**`common/utils/ICalUtilsImpl.kt`**
- `generateProtonProdId()` (iCal `PRODID` of created events) uses
  `BuildConfig.UPSTREAM_VERSION_NAME`, so our events look like the ones of the original app.

Still `BuildConfig.VERSION_NAME` (shows the TAVU version): Sentry release name, bug report,
version shown in the app (`MainActivity`).

## 3. Release signing

**`app/build.gradle.kts`**
- New signing config `tavuRelease`, created only when the environment variable
  `TAVU_KEYSTORE_FILE` is set; password, alias and key password come from
  `TAVU_KEYSTORE_PASSWORD`, `TAVU_KEY_ALIAS`, `TAVU_KEY_PASSWORD`.
- `buildTypes.release.signingConfig` = `tavuRelease` if present, otherwise `debug` (upstream:
  always `debug`).

## 4. Build and release (new files)

- **`.github/workflows/build.yml`**: builds `assembleProdRelease` on pushes to `main`, pull
  requests and manual runs. Decodes the keystore from the repository secrets
  (`ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
  `ANDROID_KEY_PASSWORD`); a build of `main` without them fails. Pushes to `main` recreate the
  rolling prerelease `latest` with `ProtonCalendar-TAVU-<version>.apk`.
- **`CLAUDE.md`**: working notes for Claude (versioning rules, builds, git).
- **`TAVU_CHANGES.md`**: this file.

## 5. Feature: duplicate events (since 2.34.2.2)

**`presentation/calendar/fragment/EventDetailsFragment.kt`**
- The trash button in the toolbar became an overflow button (`ic_proton_three_dots_vertical`)
  with a `PopupMenu`: "Duplicate" (always), "Save as template" (section 17) and "Delete"
  (only where the trash button was shown before: same condition, kept in `canDeleteEvent`),
  in this order (since 2.34.2.28).
  Each entry has an icon (`ic_proton_squares`, `tavu_ic_template`, `ic_proton_trash`;
  `setForceShowIcon(true)`, since 2.34.2.29). The button is hidden while deleting or
  while edit is loading.
- Delete runs the unchanged upstream code (`eventViewModel.onDeleteClick(...)`), now in
  `onDeleteSelected()`.
- Duplicate (`onDuplicateSelected()`) navigates to `Navigation.Deeplink.toEventDuplicate(...)`.
- New file-level constants `MENU_ITEM_DELETE`, `MENU_ITEM_DUPLICATE`.

**`common/Navigation.kt`**
- New `Deeplink.toEventDuplicate(eventId, calendarId, occurrenceNumber)`:
  `proton-calendar://protonmail.com/event/duplicate?duplicateEventId=…&duplicateCalendarId=…&duplicateOccurrenceNumber=…`

**`res/navigation/graph_main.xml`** (destination `nav_event_form`)
- New deep link `deepLinkTavuDuplicate` for the URI above.
- New arguments `duplicateEventId` (string, nullable), `duplicateCalendarId` (string,
  nullable), `duplicateOccurrenceNumber` (integer, default 0).

**`presentation/calendar/fragment/EventFormFragment.kt`**
- New init branch: with `duplicateEventId` and `duplicateCalendarId` set, the form calls
  `eventViewModel.initialiseDuplicate(...)` instead of `initialise(...)`.
- No title focus / keyboard when duplicating (upstream: always for new events).

**`presentation/calendar/viewModel/EventViewModel.kt`**
- New `initialiseDuplicate(...)`: loads and decrypts the source event (occurrence if given),
  then creates a new event through the normal create path (`initialise` with prefilled
  start/end, time zone, title, description, location) and afterwards sets recurrence rule,
  calendar (`handleCalendar`, only if events can be added to the source calendar), color
  (`handleColor`, only if the event had its own color) and notifications (copied unless the
  source uses the calendar defaults).
- Not copied: attendees, video conference links (conference text is removed from the
  description).
- At the end it resets `eventEdited`, so leaving the form without own changes does not ask to
  discard changes (same as creating a new event; since 2.34.2.4).
- New import `biweekly.util.Recurrence`.

**`res/values/strings_tavu.xml`, `res/values-de/strings_tavu.xml`** (new)
- `tavu_action_duplicate` ("Duplicate" / "Duplizieren"). Our strings live in these files, apart
  from Proton's translated `strings.xml`, so upstream merges do not conflict.

## 6. Feature: schedule view instead of the agenda (Google Calendar "Schedule" style, since 2.34.2.3)

In agenda mode, a continuous list of days covers the upstream agenda (mini calendar on top,
one day below). The upstream agenda keeps running underneath (pager, mini calendar), so the
selected date and the toolbar title still work through upstream code.

**`res/layout/fragment_month.xml`**
- New `RecyclerView` `tavuScheduleList` over the whole fragment (elevation 8dp, gone by
  default).

**`presentation/calendar/fragment/MonthFragment.kt`**
- New field `tavuSchedule: ScheduleController`, created in `onViewCreated`; an event click
  opens the event details (only decrypted events).
- New observer on `calendarViewModel.selectedDateTime` → `tavuSchedule.onDateSelected(...)`
  (e.g. the "today" button scrolls the list to today).
- `initAgendaPager(...)`: `ViewMode.AGENDA` calls `tavuSchedule.show(selectedDate)` at the end;
  `ViewMode.MONTH` and the day/3-day/week branch call `tavuSchedule.hide()` first.
- New import `domain.model.Event`, `schedule.ScheduleController`.

**New package `presentation/calendar/schedule/`**
- `ScheduleItem.kt`: row types: month header, week header, day (date, its events, today flag,
  position of the now line).
- `ScheduleItemsBuilder.kt`: builds the rows for a date range. Month header at every month
  start, week header ("7–13 Dec") at every week start (week start from the calendar settings),
  one row per day with events (multi-day events on each day, same day check as the upstream
  agenda, sorted with `sortUiEventsForAgendaView`). Days without events are left out, except
  today ("No events"). Today's now line goes before the first part-day event that starts later.
- `ScheduleAdapter.kt` (Google Calendar dark theme look, since 2.34.2.4): day label (short
  weekday "Wed" + day number; today: number in a light blue circle, weekday light blue) on the
  left, the day's events stacked on the right as blocks in the event color with title and time
  (`17:30–20:00`), day counter for multi-day events (`(2/3)`), nothing for all-day events; text
  dark on light colors, white otherwise (`TavuColors.textColorOn`); cancelled events struck
  through and faded.
- `ScheduleController.kt`: loads `getUiEventsLookupFlow` for a window of 60 days before to 120
  days after the selected date and widens it by the same amounts near the list ends (keeps the
  scroll position). Skeleton results do not replace real events. When scrolling stops in
  another month, it selects the first visible day (toolbar title follows).

**New resources**: `layout/tavu_item_schedule_month.xml`, `layout/tavu_item_schedule_week.xml`,
`layout/tavu_item_schedule_day.xml`, `layout/tavu_item_schedule_event.xml`,
`layout/tavu_item_schedule_now.xml`, `drawable/tavu_schedule_chip.xml`,
`drawable/tavu_schedule_circle.xml`, `values/colors_tavu.xml` (`tavu_today_*`, `tavu_now_line`).

**Name "Schedule"** (since 2.34.2.4): the view mode is called "Schedule" / "Terminübersicht"
instead of "Agenda" (`tavu_view_schedule`), in the side menu (`res/layout/nav_view_main.xml`,
text of `nav_view_switcher_agenda_title`) and in the default view setting
(`presentation/settings/fragment/GeneralSettingsFragment.kt`). Internally it stays
`ViewMode.AGENDA`.

## 7. Event colors like Google Calendar (since 2.34.2.4)

**New `common/utils/TavuColors.kt`**
- `toGoogle(color)`: maps each of Proton's 20 palette colors (`res/values/strings.xml`) to its own
  softer color in the style of Google Calendar (dark theme). Copper, olive, cobalt and sahara get the
  measured Google colors tomato, banana, peacock and graphite, because Google events are imported as
  these; the others are our own. Until 2.34.2.39 the 20 colors shared 11 Google colors. Other colors
  stay unchanged.
- `textColorOn(color)`: dark text on light event colors, white otherwise.

Only the displayed color changes; stored colors stay Proton's, so the web app shows Proton's palette.
`Event.getDisplayColor` itself is unchanged (the form compares it with the calendar color).
`TavuColors.toGoogle(...)` is applied at:
- `domain/model/Event.kt`: `toUiEvent(...)` and the search item (`color = ...`).
- `data/CalendarsRepositoryImpl.kt`: `displayColor` of expanded events (2 places).
- `domain/indicators/MetadataIndicatorsCalculator.kt`: skeleton `UiEvent` and month dots
  (2 places).
- `presentation/calendar/fragment/EventDetailsFragment.kt`: color bar of the event details
  (2 places).
- Since 2.34.2.40 also in every picker and list, so the picked color is the shown one:
  `common/utils/ColorUtils.kt` (color picker), `common/utils/AndroidUtils.kt` (calendar picker and
  calendar list dialog), `EventFormFragment.kt`, `EventFormPersonalFragment.kt`,
  `HolidayCalendarFormFragment.kt`, `CalendarFormFragment.kt`, `SettingsFragment.kt`,
  `SettingsCalendarListAdapter.kt`, `CalendarListAdapter.kt` (side menu),
  `ImportAssistantFragment.kt`, `MergeCalendarListAdapter.kt`.

## 8. "New event" button bottom right (since 2.34.2.4)

**`res/layout/fragment_month.xml`**
- New `FloatingActionButton` `tavuCreateEventButton` bottom right (56dp, rounded square
  `ShapeAppearance.Tavu.Fab` in new `values/styles_tavu.xml`, colors `tavu_fab_*` like Google
  Calendar), above the schedule list. Shown in every view mode.

**`presentation/calendar/fragment/MonthFragment.kt`** (`setToolbarListeners`)
- The toolbar "+" (`buttonCreate`) is hidden; the new button calls `buttonCreate.performClick()`,
  so creating runs the unchanged upstream code (start time from the selected day, check for
  writable calendars).
- New string `tavu_action_create_event` (content description).

## 9. Widget: event blocks filled with the event color (since 2.34.2.4)

**`res/layout/item_widget.xml`**
- `iv_calendar_bar` has width 0dp (the color bar is gone).
- New `ImageView` `iv_tavu_event_background` behind `rl_event_container` (rounded
  `tavu_schedule_chip`, `fitXY`).
- `rl_event_container` padding 12dp/8dp instead of `widget_calendar_item_interaction_margin`.

**`CalendarWidget.kt`** (`getViewAt`)
- Tints `iv_tavu_event_background` with the event color (hidden for the "no events today"
  row) and sets header, day counter and subheader text color with `TavuColors.textColorOn`.
- The event color itself comes from `UiEvent.displayColor`, so it is the Google color (see 7).

## 10. Time ranges with an en dash (since 2.34.2.5)

Upstream writes time ranges as `17:00 ‐ 18:00` with U+2010 (HYPHEN), which the app font
draws on the baseline. We write `17:00–18:00` (U+2013, EN DASH, no spaces, like Google
Calendar) in:
- `WidgetSnapshot.kt` (widget subheader),
- `presentation/calendar/adapter/EventAdapter.kt` (upstream agenda list),
- `domain/model/Event.kt` (search result item).

## 11. Tasks like Google Calendar (since 2.34.2.5)

Tasks are stored as **normal Proton events** (synced, encrypted, visible in Proton's own apps);
only the title marks them (`tavu/tasks/TaskTitle.kt`):
- open task: `U+2063 + title` (U+2063 INVISIBLE SEPARATOR: not drawn, not whitespace),
- done task: `U+2063 + "✓ " + title` (Proton's apps show "✓ title").
This app hides the marker and the "✓ ". A task with a time is an event without duration
(end = start), a task without time a one-day all-day event; it goes into the default calendar
and gets the calendar's default notifications (Proton's normal event notifications).

**New package `tavu/tasks/`**
- `TaskTitle.kt`: marker logic (`isTask`, `isDone`, `display`, `encode`).
- `TaskService.kt`: marks a task done / open without the form (title only). Prepares the event
  like the event form in edit mode and saves through Proton's `HandleSaveUseCase`, then
  `HandleAlarmsUseCase`; returns an error text for the user. Recurring tasks are refused.

**Creating and editing tasks: Proton's event form in task mode** (since 2.34.2.6; 2.34.2.5 had
an own editor whose save failed)
- `presentation/calendar/viewModel/EventViewModel.kt`: new `tavuTaskMode` (set in
  `initialise` from the new parameter `tavuTask` or from the title marker); 
  `persistRecurrenceFormData` stores the form title with marker (keeps the done state);
  `onSaveClick` sets end = start first (`alignTaskEndToStart`).
- `presentation/calendar/fragment/EventFormFragment.kt`: shows the title without marker /
  "✓ "; passes `tavuTask`; `applyTavuTaskMode()` hides end, time zone, participants, location
  and conference (after every visibility update); `updateConferenceSection` does nothing in task
  mode.
- `res/navigation/graph_main.xml`: argument `tavuTask` and deep link `deepLinkTavuTask`
  (`event/createTask?...&tavuTask=true`); `common/Navigation.kt`: `toTaskCreate(date, time)`.
- Switch "Event" / "Task" under the title for new entries (since 2.34.2.7, like Google):
  `res/layout/fragment_event_form.xml` new `tavu_type_switch` (two chips,
  `drawable/tavu_type_chip.xml`) between title and all-day row (the all-day row now hangs below
  it); `EventViewModel.setTavuTaskMode()` moves the title marker along and re-posts the event;
  `applyTavuTaskMode()` also shows end and location again in event mode.

**Task details** (since 2.34.2.8, like Google): tapping a task (schedule view, pending tasks
screen, widget) opens Proton's event details: edit (pencil), delete / duplicate (menu).
`presentation/calendar/fragment/EventDetailsFragment.kt` shows tasks with their title without
marker (struck through when done), only the start as date (and time unless all-day), and a pill
button "Mark completed" / "Mark uncompleted" bottom right (`tavu_task_done_button` in
`res/layout/fragment_event_details.xml`, `drawable/tavu_pill_button.xml`; not for recurring
tasks or calendars without edit rights); it calls `TaskService.setDone` and closes the details.

**"Pending tasks" screen** (since 2.34.2.7, like Google's)
- New `tavu/tasks/PendingTasksFragment.kt` + `res/layout/tavu_fragment_pending_tasks.xml`:
  open tasks of the last 90 days, one row per day, newest first, day label with the month
  ("Dec 1"); check circle = done, tap = event form. Nav destination `nav_tavu_pending_tasks`,
  deep link `tavu/pendingTasks`, `Navigation.Deeplink.toTavuPendingTasks()`.
- Opened by the "N pending tasks" row of the schedule view (it no longer expands) and of the
  widget: the widget sends the "show day" intent with `tavuPendingTasks=true`
  (`TAVU_PENDING_TASKS_PARAM` in `CalendarWidget.kt`); `presentation/main/MainActivity.kt`
  opens the screen after showing the day and pops it in `safeNavigateToDialogFragment`.

**Schedule view** (`presentation/calendar/schedule/`)
- `ScheduleItemsBuilder`: open tasks of earlier days stay on their day (like Google) and are also
  counted as `pendingTasks` of today. `ScheduleItem.Day.pendingTasks` (new).
- `ScheduleAdapter`: tasks as blue blocks (`tavu_task_background`, Google task blue) with a check
  circle (`tavu_ic_task_open` / `tavu_ic_task_done`); tap on the circle = done/open, tap on the
  block = event details; done tasks struck through and faded. Today: row "N pending tasks"
  (`tavu_item_schedule_pending.xml`) after the all-day events; tap opens the "Pending tasks"
  screen. `monthLabels` shows the month instead of the weekday (pending screen).
- `ScheduleController`: the window reaches at least 90 days back (`PENDING_TASK_DAYS`), so older
  open tasks are not counted. New callbacks `onTaskClick`, `onTaskToggle`.
- `res/layout/tavu_item_schedule_event.xml`: horizontal, with the check circle `task_check`.

**`presentation/calendar/fragment/MonthFragment.kt`**
- Injects `TaskService`; schedule callbacks open the event form / mark done.
- The "new event" button opens a menu "Event" / "Task" (event = upstream create code as before,
  task = event form in task mode for the selected day: now on today, 09:00 on other days).

**Widget**
- `CalendarWidgetUpdateCoordinator.kt`: loads events from 90 days back
  (`TAVU_PENDING_TASK_DAYS`) instead of from today, for pending tasks.
- `WidgetSnapshot.kt` (since 2.34.2.9): no "All day" line for all-day events (and middle days
  of multi-day events), the subheader is hidden when empty; time and location joined with " • ".
- `WidgetSnapshot.kt`: open tasks of earlier days become one "N pending tasks" row on today
  (it takes today's date column); open tasks stay visible after their time; tasks show only
  their time (nothing when all-day); titles without marker; done tasks struck through.
- `CalendarWidget.kt`: `WidgetEvent` has `isTask`, `isTaskDone`, `pendingTaskCount` (new);
  `bindTavuTask()` (called last in `getViewAt`, so its click intents win) colors tasks (task
  blue + check circle) and the pending row; tasks keep the upstream click (event details), the
  pending row opens the "Pending tasks" screen; the pending row's single text line gets top padding to be centered. The factory gets the application context (for colors
  and the plural text).
- `res/layout/item_widget.xml`: new `iv_tavu_task_icon` in `rl_event_container`; header and
  subheader are placed after it.

**New resources**: `drawable/tavu_ic_task_open.xml`, `drawable/tavu_ic_task_done.xml`,
`layout/tavu_item_schedule_pending.xml`, colors
`tavu_task_background`, `tavu_pending_background`, strings `tavu_task`, `tavu_task_mark_done`,
`tavu_task_save_error`, `tavu_event`, plurals `tavu_pending_tasks`.

Known limits: Proton's month/day/week views and search show tasks as normal events (done ones
with "✓ "); recurring tasks cannot be ticked off; open tasks older than 90 days are not shown as
pending.

**Month header** (since 2.34.2.7): `TextStyle.FULL` instead of `FULL_STANDALONE` (some Android
locales returned "12" instead of the month name).

**Schedule typography** (since 2.34.2.6): `values/styles_tavu.xml` `Text.Tavu.Schedule*` (no
letter spacing, no extra line spacing, medium title), chip radius 12dp, larger day number.

## 12. Log export always available (since 2.34.2.6)

`presentation/settings/fragment/SettingsFragment.kt`: "Share logs" / "Save logs to disk" are
always shown (upstream: only with the remote feature flag `isLogsExportEnabled`), to debug our
changes on the phone.

## 13. Saving and deleting in the background (since 2.34.2.10)

Upstream keeps the form / details open with a loading state until the server answered. Like
Google Calendar, they now close right away; the work continues in the background.

- New `tavu/background/TavuBackground.kt`: app-wide `scope` (main dispatcher, outlives
  fragments) and `messages` (result snackbars).
- `presentation/calendar/viewModel/EventViewModel.kt`:
  - `handleSave`: for events without attendees (nothing to ask or mail any more) it calls
    `tavuSaveInBackground` after the meet preparation: the form closes with "Saving…"
    (`DisplaySnackReturnToMonth`), `HandleSaveUseCase` + `HandleAlarmsUseCase` run in
    `TavuBackground.scope`, then "Event created/updated" or "Could not save: <reason>" with
    "Reopen". Events with attendees keep the upstream flow.
  - "Reopen": `TavuRestoreSnapshot` keeps the form input; `initialiseTavuRestore` initialises
    the form like create/edit and puts the input back.
  - Delete without participants (single event, recurring with "this / all" choice, disabled
    calendar): `tavuStartBackgroundDelete()` closes the details with "Deleting…" right after
    the confirmation; `handleDeleteResult` reports through `TavuBackground` instead of the
    (closed) details. Deleting as organizer / attendee keeps the upstream flow.
- `presentation/calendar/fragment/EventFormFragment.kt`: new init branch for `tavuRestore`.
- `res/navigation/graph_main.xml`: argument `tavuRestore`, deep link `deepLinkTavuRestore`;
  `common/Navigation.kt`: `toTavuRestore(...)`.
- `presentation/main/MainActivity.kt`: `observeTavuBackgroundMessages()` shows the result
  snackbars (with the "Reopen" action).
- Strings `tavu_saving`, `tavu_deleting`, `tavu_save_failed`, `tavu_delete_failed`,
  `tavu_reopen`.

Also since 2.34.2.10: in the widget, single-line blocks (all-day events without subheader) get
the same top padding as the pending row, so their title is centered.

Since 2.34.2.11:
- Marking tasks done / open no longer waits: `TaskService.setDoneInBackground` runs `setDone` in
  `TavuBackground.scope` and reports "Task completed" / "Task marked as not completed" or the
  error. The details button closes the details right away; the check circle in the schedule
  view shows the new state at once (`ScheduleAdapter`), the pending screen too.
- `ScheduleController`: reports the day at the top of the list on every scroll stop (not only on
  month changes) and ignores repeated emissions of the date it already handled, so returning
  from the details keeps the list where it was instead of jumping to an older selection (today).

## 14. Task list (since 2.34.2.12)

A check button in the calendar's toolbar (right of "today", like Google Calendar) opens the screen
"Tasks": all open tasks by date (overdue dates in red) and, folded, the completed ones. Check circle
= done / open, tap = details, "+" = new task. One list only; no stars. The "Pending tasks" screen
stays as it is.

- `tavu/tasks/TaskListFragment.kt`, `TaskListAdapter.kt`, `TaskListLoader.kt` (new);
  `layout/tavu_fragment_task_list.xml`, `tavu_item_task.xml`, `tavu_item_tasks_completed.xml`,
  `drawable/tavu_ic_tasks.xml`, `tavu_ic_clock.xml`, `tavu_ic_expand.xml` (new); strings
  `tavu_tasks*`, `tavu_task_new`.
- `TaskListLoader`: titles are encrypted, so it decrypts all stored events of the visible calendars
  to find the tasks. The app stores only the periods the user looked at, so opening the screen also
  downloads missing or outdated events, at most every 3 hours per calendar (`fetchMissing`; since
  2.34.2.13 only from 6 months ago to 5 years ahead, by event metadata in windows of 42 days;
  2.34.2.12 downloaded every event of all years). Since 2.34.2.15 only the default calendar and
  calendars with known tasks, and only events that can be tasks (all-day or without duration); it
  goes on where it stopped, skips single failing events, shows the reason of an error and has no
  progress bar. Events outside of this range appear only if they are stored on the device already.
- Recurring tasks: one row for the next occurrence; they cannot be ticked off (as before).
- `data/db/EventOccurrencesDao.kt`: query `tavuFlowAll` (no schema change).
- `TaskService.setDoneInBackground`: new `onError`, so the list can take back a tick.
- `MonthFragment.kt` (button), `common/Navigation.kt` (`toTavuTasks`), `MainActivity.kt`
  (`safeNavigateToDialogFragment`), `res/navigation/graph_main.xml` (`nav_tavu_tasks`).

## 15. Update check

- Whenever the main screen comes to the front, the app reads the title of our GitHub release `latest`
  in the background (at most every 5 minutes). If that version is newer than the installed one, a dialog
  locks the app until that version is skipped ("Skip this version"; the next newer release shows
  the dialog again) or installed; "Open download page" keeps it open. Errors (e.g. offline) show nothing. Only the main screen is locked.
- `app/src/main/java/.../tavu/update/TavuUpdateCheck.kt` (new, same file in all TAVU apps),
  `res/values*/strings_tavu_update.xml` (new), provider in `AndroidManifest.xml`.
- It needs a public repository and the release title "TAVU <version> (...)" that the CI writes. If
  the repository becomes private, the check finds nothing without any message.

## 16. Search (since 2.34.2.17)

A magnifier button in the calendar's toolbar (left of "today") opens a search like Google Calendar's:
results by year and day in the look of the schedule view, opened at today. Searches title,
description, location, organizer and participants of the visible calendars; all words must match.

- Upstream has a search that is switched off by a feature flag. We use its encrypted index
  (`SearchDatabase`) and its download (`FetchCalendarsWorker`), but not its screen.
- `tavu/search/EventSearch.kt`: opening the search starts the download of all events on its own
  (no question first); searching works meanwhile. Afterwards it looks for new events at most every
  3 hours and downloads everything again once a week, because the app does not notice all changes
  made on other devices. Recurring events: 1 year back to 2 years ahead.
- `tavu/search/EventSearchFragment.kt`, `layout/tavu_fragment_search.xml` (new), strings `tavu_search*`.
- `res/navigation/graph_main.xml`: `nav_search` opens our screen; `MonthFragment.kt`: button without the
  flag; `ScheduleItem.kt`, `ScheduleAdapter.kt`: year headers.
- The flag still hides upstream's search setting and its "new" dialog.
- Faster download since 2.34.2.18, `tavu/search/SearchDownload.kt` (new), used by
  `FetchCalendarsWorker.kt`: first indexes the events that are on the device already; then downloads
  pages of 100 events (`getEventsForExport`, which upstream never calls) instead of one request per
  event, falling back to the old way if the server does not offer pages; only visible calendars;
  stores a page in one transaction and decrypts it in parallel. `SearchDao.kt`: an event indexed in
  the same version is not decrypted again. `ValueStore.kt`: new keys for the progress.

## 17. Event templates (since 2.34.2.20; template editor since 2.34.2.21, times since 2.34.2.22)

A template is an event without a date, with its own unique name; a "/" in the name makes folders
("Work/Meetings/Daily"). Templates are stored only on this device (shared preferences
`tavu_event_templates`, JSON); the settings export and import them as a file.

- **Template editor:** Proton's event form in template mode (`EventViewModel.tavuTemplateMode`,
  shared view model, so every form sets it at init). A name field on top (`tavu_template_name`,
  checked while typing: names are unique; empty or taken names block "Save"), no task switch, no
  dates ("Start" / "End", "End (+N days)" for longer events; the start date cannot be picked).
  Start and end time are optional: a "×" next to each (`tavu_template_clear_start` / `_end`)
  removes it and "—" is shown; a tap on the time sets it again (`tavuTemplateHasStart` /
  `tavuTemplateHasEnd`). New templates take no times. Toolbar: "Delete" (trash, asks first; only
  for stored templates) and "Save". "Save" stores the template (renaming replaces the old one);
  "Save" and "Delete" end in the calendar (`jumpToMonthView`), also when the editor came from the
  settings (since 2.34.2.23). Back without saving asks to discard changes like the event form and
  goes back where the editor came from. Adding participants
  does not ask for a video conference here.
- **Times when used:** start = the template's start time, otherwise like a new event (now today,
  08:00 on other days). End = the template's end time (the next day if it is not after a start time
  of the template); without one, or when it would end before a start that is not the template's,
  the calendar's default event length.
- **New template from the event form:** toolbar button left of "Save" (`tavu_ic_template`), not for
  tasks. Opens the template editor with the form as it is, also with unsaved changes (without
  start and end time). With unsaved changes it first asks "Save the changes?": "Save" saves the
  event as usual and opens the editor once the form closed (`onDestroy`); "Discard" opens the editor
  in place of the form; "Cancel". The form data travels as Base64 JSON (`EventTemplate.encode`) in
  the deep link `event/templateDraft`.
- **New template from an event:** event details, "..." menu, "Save as template" (not for tasks):
  the editor is filled like "Duplicate" (`initialiseDuplicate`, deep link
  `event/duplicateAsTemplate`; participants are not taken, like with "Duplicate").
- **Using:** the "new event" button offers "Event", "Event from template", "Task". The picker lists
  folders first, then templates, alphabetically; folders open and close in the same list. The event
  form opens prefilled on the selected day; nothing is saved until "Save". The calendar is used only if events can
  still be added to it; the recurrence rule is moved to the new date (`adjustRRuleToStartDate`,
  weekdays, "second Tuesday", end date). Participants are added like in the participants screen.
- Kept in a template: title, description, location, calendar, own color, all-day, start and end
  time (each optional; JSON `startTime`, `endTime`; templates of 2.34.2.20 / .21 with
  `durationMinutes` are read as start + duration), number of days of all-day events, time zone,
  recurrence rule, notifications (as they are in the form) and participants. Not kept: date, video
  conference.
- **Settings:** entry "Event templates" (below the account items) opens its own page
  (`EventTemplatesFragment`, `layout/tavu_fragment_event_templates.xml`, nav destination
  `nav_tavu_event_templates`, deep link `tavu/templates`; since 2.34.2.24, before a dialog): the
  templates as a tree like the picker; a tap opens the template editor (rename and delete there).
  The "..." menu imports and exports them (`calendar-templates.json`; a template of the same name
  is replaced on import). Back returns to the settings.
- New package `tavu/templates/`: `EventTemplate.kt` (model, Base64 encoding, `EventTemplateStore`),
  `EventTemplateDialogs.kt` (picker, `fillTree`, folder tree `TemplateFolder`),
  `EventTemplatesFragment.kt` (settings page).
- `presentation/calendar/viewModel/EventViewModel.kt`: `tavuTemplateMode`,
  `tavuTemplateOriginalName`, `tavuTemplateHasStart`, `tavuTemplateHasEnd`, `tavuTemplateFromForm`,
  `tavuFormStartTime`,
  `tavuHasEvent`, `initialiseFromTemplate`; `handleAttendee` asks for no conference in template
  mode.
- `presentation/calendar/fragment/EventFormFragment.kt`: toolbar button, `onTavuSaveAsTemplate`,
  `openTavuTemplateDraft`, `saveTavuTemplate`, `onTavuDeleteTemplate`, `tavuTemplateNameError`,
  `setUpTavuTemplateEditor`,
  `applyTavuTemplateMode` (called from `applyTavuTaskMode`), `onDestroy`, init branches for
  `tavuTemplateName`, `tavuTemplateEdit`, `tavuTemplateDraft`, `tavuAsTemplate`;
  `navigateAwayFromForm` goes back in template mode. `res/layout/fragment_event_form.xml`:
  `tavu_template_name`, `tavu_template_name_info`, `tavu_template_clear_start`,
  `tavu_template_clear_end`; the time pickers set `tavuTemplateHasStart` / `tavuTemplateHasEnd`.
- `presentation/calendar/fragment/EventDetailsFragment.kt`: menu entry `MENU_ITEM_TEMPLATE`.
- `presentation/calendar/fragment/MonthFragment.kt`: menu entry; `presentation/settings/fragment/
  SettingsFragment.kt`: settings entry; `common/Navigation.kt` `toTavuTemplates`,
  `toEventFromTemplate`, `toTemplateEdit`, `toTemplateDraft`, `toEventAsTemplate`;
  `res/navigation/graph_main.xml` deep links `deepLinkTavuTemplate` (`event/createFromTemplate`),
  `deepLinkTavuTemplateEdit`, `deepLinkTavuTemplateDraft`, `deepLinkTavuEventAsTemplate` and
  arguments `tavuTemplateName`, `tavuTemplateEdit`, `tavuTemplateDraft`, `tavuAsTemplate`.
- New resources: `drawable/tavu_ic_template.xml`, strings `tavu_template*`, `tavu_templates`,
  plurals `tavu_template_imported`, `tavu_template_end_days`.

## 18. Length after the time range (since 2.34.2.25)

Events with a time that last less than a day show their length after the time range, in a fainter
color (60 % of the text color): "15:00–16:30 (1:30)".
- New `common/utils/TavuDuration.kt`: `text`, `suffix` (" (1:30)"), `append` (range + faded
  length), `fade` (fades every " (h:mm)" of a text that got its color later).
- Schedule view `presentation/calendar/schedule/ScheduleAdapter.kt`, upstream agenda
  `presentation/calendar/adapter/EventAdapter.kt`, event details
  `presentation/calendar/fragment/EventDetailsFragment.kt` (not for all-day events and tasks):
  `append`.
- Widget: `WidgetSnapshot.kt` adds the `suffix`, `CalendarWidget.kt` fades it. Search results:
  `domain/model/Event.kt` adds it, `presentation/calendar/adapter/TimelineEventAdapter.kt` fades it.
- Event form (since 2.34.2.39): row "Duration 3:30" below the end (`res/layout/fragment_event_form.xml`
  `tavu_duration*`, `EventFormFragment.showTavuDuration`), updated with every change of start or end.
  Hidden for all-day events, tasks, a day or more, and templates without both times.

## 19. Events with a time before all-day events (since 2.34.2.26)

Within a day, events with a time come first (by start), then all-day and multi-day events (upstream:
the other way round).
- Widget: `WidgetSnapshot.kt` (sorting of each day).
- Schedule view: `presentation/calendar/schedule/ScheduleItemsBuilder.kt` sorts by itself instead of
  upstream's `sortUiEventsForAgendaView` (which stays for upstream's agenda); the now line goes before
  the next event with a time, otherwise after the last one (before the all-day events).
  `ScheduleAdapter.kt`: the "N pending tasks" row goes first in the day (before: after the all-day
  events at the top).

## 20. "+" in the schedule view: always today (since 2.34.2.27)

In the schedule view, the selected day is the day at the top of the list, so it follows the
scrolling. "Event", "Event from template" and "Task" of the "+" button therefore take today there
instead (start time now, rounded); the other view modes keep the selected day.
- `presentation/calendar/fragment/MonthFragment.kt`: `tavuCreateDate()`, used by the "+" menu and
  by `buttonCreate`.

## 21. Month label follows the schedule while scrolling (since 2.34.2.30)

- `presentation/calendar/schedule/ScheduleController.kt`: `onScrolled` calls the new
  `reportVisibleMonthIfChanged()`, which selects the top date as soon as its month differs from
  the shown one. Before, the month label changed only when scrolling had stopped
  (`SCROLL_STATE_IDLE`, still reported as before).
- Since 2.34.2.31: a jump to a date ("Today" in the toolbar, a date picked elsewhere) first stops
  a running fling (`recyclerView.stopScroll()` in `onDateSelected` and `scrollToDate`), and no
  date is reported while a jump is still loading (`pendingScrollDate`). Before, "Today" during a
  fling made the list jump back and forth and end on another day. "Today" calls the new
  `ScheduleController.jumpTo(...)` (`MonthFragment`, `buttonToday`), so it also jumps when today is
  already the selected date.

## 22. Done tasks are not shown in the widget (since 2.34.2.32)

- `WidgetSnapshot.kt` (`toWidgetSnapshot`): tasks marked done are filtered out of the day rows
  (before, they stayed visible struck through until their time had passed). The app views still
  show them.

## 23. Saved events show at once (since 2.34.2.33)

- New `tavu/background/TavuPendingEvents.kt`: while an event is saved in the background, every
  event list (`CalendarViewModel.getUiEventsLookupFlow`, so month, schedule, day/week views and
  the task list) shows it from the local state of the form: a new event is added, an edited one
  replaces its old version. After the save the stored event takes over (as soon as a list has an
  event with the same title, start and end; at most 10 s later); on failure the old state comes
  back. Only for events that do not repeat (and did not repeat before); recurring events keep
  the upstream way (shown after the server answered).
- `EventViewModel.tavuSaveInBackground(...)`: `TavuPendingEvents.add/saved/failed`.
- `CalendarViewModel.getUiEventsLookupFlow(...)`: combined with `TavuPendingEvents.changes`.
- The widget still updates after the save (`widgetRefresher.broadcastRefresh()`).
- Since 2.34.2.34: deleting hides the event at once (`TavuPendingEvents.hide/deleted/failed`, from
  `EventViewModel.tavuStartBackgroundDelete(occurrence, fromOccurrence)`: one occurrence, this and the
  following ones, or all). Deletes from the swipe/list actions (`CalendarViewModel.handleDeleteEvent`)
  keep the upstream way.
- Since 2.34.2.34: the event details of an event still being saved wait for the save
  (`TavuPendingEvents.awaitStored`, `EventDetailsFragment.shownEventId/shownCalendarId`); a new
  event then opens with its stored id (looked up by UID after the save). Before, tapping a new
  event right away showed "The event does not exist".
- Since 2.34.2.35: a new all-day event no longer shows twice (the pending copy gets the end the
  save gives it, `adjustOutgoingAllDayEvent`; before, it ended a day early and did not match the
  stored one). After the save a new event is replaced by the stored one with the same UID. A
  pending event that is deleted meanwhile is hidden too. Deleting a changed single occurrence of
  a series ("this event") hides it at once.

## 24. Toolbar keeps its colour while scrolling (since 2.34.2.36)

- `res/layout/fragment_base.xml`: `app:liftOnScroll="false"` (upstream `true`). With it, the toolbar
  turned dark grey while the schedule list scrolled.

## 25. Changes from elsewhere show up soon (since 2.34.2.37)

- New `tavu/background/TavuAutoRefresh.kt`: asks the calendar event loops
  (`EventManagerProvider.getAll(userId)`, type `Calendar`) to `process()` now.
- `presentation/main/MainActivity.kt`: runs it when the app comes to the front and every 60 s while
  it is visible (`repeatOnLifecycle(STARTED)`), so an event added in the browser appears without
  the manual "Refresh" in the side menu.

## 26. Icons in the popup menus (since 2.34.2.38)

- New `common/utils/TavuMenuIcons.kt` (`MenuItem.tavuIcon`, tinted like the menu text;
  `PopupMenu.tavuShowIcons`), new `drawable/tavu_ic_import.xml`, `drawable/tavu_ic_export.xml`.
- "+" menu (`MonthFragment`): Event, Event from template, Task with icons. Templates page "..."
  (`EventTemplatesFragment`): Import, Export with icons. Event details "..." (section 5) uses the
  same tint now.
