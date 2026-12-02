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
  with a `PopupMenu`: "Delete" (only where the trash button was shown before: same condition,
  kept in `canDeleteEvent`) and "Duplicate" (always). The button is hidden while deleting or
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
- `ScheduleItem.kt`: row types (month header, week header, event row, empty today, now line).
- `ScheduleItemsBuilder.kt`: builds the rows for a date range. Month header at every month
  start, week header ("7–13 Dec") at every week start (week start from the calendar settings),
  events per day (multi-day events on each day, same day check as the upstream agenda, sorted
  with `sortUiEventsForAgendaView`). Days without events are left out, except today ("No
  events"). Today gets a line at the current time before the first part-day event that starts
  later.
- `ScheduleAdapter.kt`: day label (short weekday + day number, today in the accent color) on
  the first row of a day; events as blocks in the event color with title and time
  (`17:30–20:00`), day counter for multi-day events (`(2/3)`), nothing for all-day events;
  cancelled events struck through and faded.
- `ScheduleController.kt`: loads `getUiEventsLookupFlow` for a window of 60 days before to 120
  days after the selected date and widens it by the same amounts near the list ends (keeps the
  scroll position). Skeleton results do not replace real events. When scrolling stops in
  another month, it selects the first visible day (toolbar title follows).

**New resources**: `layout/tavu_item_schedule_month.xml`, `layout/tavu_item_schedule_week.xml`,
`layout/tavu_item_schedule_row.xml`, `drawable/tavu_schedule_chip.xml`,
`drawable/tavu_schedule_circle.xml`.
