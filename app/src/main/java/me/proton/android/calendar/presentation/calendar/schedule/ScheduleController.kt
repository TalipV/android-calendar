package me.proton.android.calendar.presentation.calendar.schedule

import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.proton.android.calendar.common.utils.AndroidUtils
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.CalendarsRepository.EventsWindow
import me.proton.android.calendar.domain.model.UiEvent
import me.proton.android.calendar.domain.usecase.DecryptionPriority
import me.proton.android.calendar.presentation.calendar.viewModel.CalendarViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * TAVU: drives the schedule view, a continuous list of days with their events (like Google
 * Calendar's "Schedule"). It replaces the agenda view (mini calendar + one day) in the agenda mode.
 *
 * Loads a window of days around the selected date and widens it while the user scrolls.
 * Scrolling into another month selects a day of that month, so the toolbar title follows;
 * a date selected from outside (e.g. the "today" button) scrolls the list there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleController(
    private val lifecycleOwner: LifecycleOwner,
    private val recyclerView: RecyclerView,
    private val calendarViewModel: CalendarViewModel,
    onEventClick: (UiEvent) -> Unit,
    onTaskClick: (UiEvent) -> Unit,
    onTaskToggle: (UiEvent) -> Unit,
    onPendingTasksClick: () -> Unit
) {
    private val adapter = ScheduleAdapter(onEventClick, onTaskClick, onTaskToggle, onPendingTasksClick)
    private val layoutManager = LinearLayoutManager(recyclerView.context)

    private val window = MutableStateFlow<EventsWindow?>(null)
    private var loadedWindow: EventsWindow? = null
    private var showingRealEvents = false

    private var weekStart: DayOfWeek = DayOfWeek.MONDAY
    private var pendingScrollDate: LocalDate? = null
    private var lastReportedDate: LocalDate? = null

    var isShown = false
        private set

    init {
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        recyclerView.itemAnimator = null
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) {
                    widenWindowIfNeeded()
                    // TAVU: the month label follows at once when another month reaches the top
                    reportVisibleMonthIfChanged()
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                // TAVU: not while a jump to a date is still loading
                if (newState == RecyclerView.SCROLL_STATE_IDLE && pendingScrollDate == null) reportVisibleMonth()
            }
        })

        lifecycleOwner.lifecycleScope.launch {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                window.flatMapLatest { window ->
                    if (window == null) emptyFlow()
                    else calendarViewModel.getUiEventsLookupFlow(
                        window.fromDate,
                        window.toDate,
                        window.timeZoneId,
                        priority = DecryptionPriority.Visible
                    ).map { window to it }
                }.collectLatest { (window, result) ->
                    onEventsResult(window, result)
                }
            }
        }
    }

    fun show(date: LocalDate) {
        isShown = true
        recyclerView.visibility = View.VISIBLE
        lifecycleOwner.lifecycleScope.launch {
            val timeZoneId = calendarViewModel.getTimeZoneId()?.id ?: ZoneId.systemDefault().id
            adapter.timeZoneId = timeZoneId
            adapter.is24Hour = calendarViewModel.timeFormatIs24Hour(recyclerView.context)
            calendarViewModel.getWeekStart()?.let { weekStart = AndroidUtils.getWeekStartDayOfWeek(it) }
            loadAround(date, timeZoneId)
        }
    }

    fun hide() {
        isShown = false
        recyclerView.visibility = View.GONE
        window.value = null
        loadedWindow = null
        showingRealEvents = false
        adapter.submitList(emptyList())
    }

    /**
     * Called for every date selection; scrolls there unless the selection came from this list or
     * is the date it already handled (the selection is emitted again e.g. when dialogs close).
     */
    fun onDateSelected(date: LocalDate) {
        if (!isShown || date == lastReportedDate) return
        lastReportedDate = date
        // TAVU: a fling still running would carry on from the new place and select other days
        recyclerView.stopScroll()
        val current = window.value
        if (current != null && !date.isBefore(current.fromDate) && !date.isAfter(current.toDate) && adapter.itemCount > 0) {
            scrollToDate(date)
        } else {
            loadAround(date, current?.timeZoneId ?: adapter.timeZoneId)
        }
    }

    /**
     * TAVU: "Today" in the toolbar: always jumps, also when the selection already is that date (it is
     * not emitted again then, but the list may have been scrolled away from it).
     */
    fun jumpTo(date: LocalDate) {
        lastReportedDate = null
        onDateSelected(date)
    }

    private fun loadAround(date: LocalDate, timeZoneId: String) {
        pendingScrollDate = date
        showingRealEvents = false
        // Reach at least PENDING_TASK_DAYS back, so open tasks of earlier days show up as pending on today
        val today = LocalDate.now(ZoneId.of(timeZoneId))
        val fromDate = minOf(date.minusDays(DAYS_BEFORE), today.minusDays(PENDING_TASK_DAYS))
        window.value = EventsWindow(fromDate, date.plusDays(DAYS_AFTER), timeZoneId)
    }

    private fun onEventsResult(window: EventsWindow, result: CalendarsRepository.GetEventsResult<UiEvent>) {
        if (!isShown || result !is CalendarsRepository.GetEventsResult.Success) return
        // Already showing real events: don't replace them with a skeleton, wait for the real update
        if (result.isSkeleton && showingRealEvents) return

        val zone = ZoneId.of(window.timeZoneId)
        val items = ScheduleItemsBuilder.build(
            fromDate = window.fromDate,
            toDate = window.toDate,
            events = result.events,
            timeZoneId = window.timeZoneId,
            today = LocalDate.now(zone),
            now = ZonedDateTime.now(zone),
            weekStart = weekStart
        )

        // Keep the item at the top where it is when rows are added above it
        val anchor = layoutManager.findFirstVisibleItemPosition()
            .takeIf { it != RecyclerView.NO_POSITION && it < adapter.itemCount }
            ?.let { position ->
                val offset = layoutManager.findViewByPosition(position)?.top ?: 0
                adapter.currentList[position].key to offset
            }

        adapter.submitList(items) {
            loadedWindow = window
            showingRealEvents = !result.isSkeleton
            val scrollDate = pendingScrollDate
            if (scrollDate != null) {
                scrollToDate(scrollDate)
                pendingScrollDate = null
            } else if (anchor != null) {
                val index = adapter.currentList.indexOfFirst { it.key == anchor.first }
                if (index >= 0) layoutManager.scrollToPositionWithOffset(index, anchor.second)
            }
        }
    }

    private fun scrollToDate(date: LocalDate) {
        recyclerView.stopScroll() // TAVU: see onDateSelected
        val list = adapter.currentList
        // first day row on or after the date; days without events have no row
        val index = list.indexOfFirst { it is ScheduleItem.Day && !it.date.isBefore(date) }
            .takeIf { it >= 0 } ?: return
        layoutManager.scrollToPositionWithOffset(index, 0)
    }

    private fun widenWindowIfNeeded() {
        val current = window.value ?: return
        if (current != loadedWindow) return // still loading the last change
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION) return

        if (last >= adapter.itemCount - EDGE_ITEMS) {
            window.value = current.copy(toDate = current.toDate.plusDays(DAYS_AFTER))
        } else if (first <= EDGE_ITEMS) {
            window.value = current.copy(fromDate = current.fromDate.minusDays(DAYS_BEFORE))
        }
    }

    /**
     * TAVU: while scrolling, report the top date only when its month differs from the shown one.
     * Not while a jump to a date is still loading (the list shows the old place until then).
     */
    private fun reportVisibleMonthIfChanged() {
        if (pendingScrollDate != null) return
        val position = layoutManager.findFirstVisibleItemPosition()
        if (position == RecyclerView.NO_POSITION || position >= adapter.itemCount) return
        val topDate = adapter.currentList[position].date
        val shown = calendarViewModel.selectedDateTime.value?.first ?: lastReportedDate
        if (shown != null && shown.year == topDate.year && shown.month == topDate.month) return
        reportVisibleMonth()
    }

    /**
     * Selects the day at the top of the list, so the toolbar shows its month and returning from
     * other screens keeps the list there (instead of an older selection such as today).
     */
    private fun reportVisibleMonth() {
        val position = layoutManager.findFirstVisibleItemPosition()
        if (position == RecyclerView.NO_POSITION || position >= adapter.itemCount) return
        val topDate = adapter.currentList[position].date
        if (calendarViewModel.selectedDateTime.value?.first == topDate) return
        lastReportedDate = topDate
        calendarViewModel.handleDaySelected(topDate)
    }

    private companion object {
        const val DAYS_BEFORE = 60L
        const val DAYS_AFTER = 120L
        const val EDGE_ITEMS = 8
        const val PENDING_TASK_DAYS = 90L
    }
}
