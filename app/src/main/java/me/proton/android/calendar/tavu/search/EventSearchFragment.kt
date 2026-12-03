package me.proton.android.calendar.tavu.search

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.work.WorkInfo
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import me.proton.android.calendar.R
import me.proton.android.calendar.common.Navigation
import me.proton.android.calendar.common.SEARCH_MIN_QUERY_LENGTH
import me.proton.android.calendar.common.utils.AndroidUtils.clearFocusAndHideKeyboard
import me.proton.android.calendar.common.utils.AndroidUtils.onTextChange
import me.proton.android.calendar.common.utils.AndroidUtils.showKeyboard
import me.proton.android.calendar.common.worker.FetchCalendarsWorker
import me.proton.android.calendar.databinding.TavuFragmentSearchBinding
import me.proton.android.calendar.domain.model.UiEvent
import me.proton.android.calendar.presentation.calendar.schedule.ScheduleAdapter
import me.proton.android.calendar.presentation.calendar.schedule.ScheduleItem
import me.proton.android.calendar.presentation.calendar.viewModel.CalendarViewModel
import me.proton.android.calendar.presentation.main.fragment.BaseDialogFragment
import me.proton.android.calendar.tavu.tasks.TaskService
import me.proton.android.calendar.tavu.tasks.TaskTitle
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * TAVU: search screen like Google Calendar's: results by year and day, opened at today. Replaces
 * upstream's SearchFragment (same destination `nav_search`).
 */
@AndroidEntryPoint
class EventSearchFragment : BaseDialogFragment<TavuFragmentSearchBinding>() {

    override val TAG = "TavuEventSearchFragment"
    override val layoutResourceId = R.layout.tavu_fragment_search
    override val isScrollable = false

    @Inject
    lateinit var eventSearch: EventSearch

    @Inject
    lateinit var taskService: TaskService

    private val calendarViewModel: CalendarViewModel by activityViewModels()

    override fun getViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
        TavuFragmentSearchBinding.inflate(inflater, container, false)

    override fun onBackPressedCustom() {
        close()
    }

    private fun close() {
        requireActivity().clearFocusAndHideKeyboard(view)
        if (!findNavController().navigateUp()) dismiss()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        dialogAppbar.isVisible = false

        val adapter = ScheduleAdapter(
            onEventClick = ::openDetails,
            onTaskClick = ::openDetails,
            onTaskToggle = { task ->
                taskService.setDoneInBackground(task.id, task.calendarId, !TaskTitle.isDone(task.summary))
            }
        ).apply { monthLabels = true }

        with(binding) {
            buttonBack.setOnClickListener { close() }
            buttonClear.setOnClickListener {
                searchInput.text.clear()
                searchInput.requestFocus()
                requireContext().showKeyboard()
            }
            listResults.layoutManager = LinearLayoutManager(requireContext())
            listResults.itemAnimator = null
            listResults.adapter = adapter
            listResults.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        requireActivity().clearFocusAndHideKeyboard(view)
                    }
                }
            })
        }

        viewLifecycleOwner.lifecycleScope.launch { eventSearch.startDownload() }
        eventSearch.download.observe(viewLifecycleOwner, ::showDownload)
        viewLifecycleOwner.lifecycleScope.launch { observeQuery(adapter) }

        if (savedInstanceState == null) {
            binding.searchInput.requestFocus()
            requireContext().showKeyboard()
        }
    }

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private suspend fun observeQuery(adapter: ScheduleAdapter) {
        val zoneId = calendarViewModel.getTimeZoneId() ?: ZoneId.systemDefault()
        adapter.timeZoneId = zoneId.id
        adapter.is24Hour = calendarViewModel.timeFormatIs24Hour(requireContext())
        val userEmails = calendarViewModel.getUserEmails().orEmpty()
        val isFreeUser = calendarViewModel.isFreeUser() ?: true

        binding.searchInput.onTextChange()
            .map { it.toString() }
            .onStart { emit(binding.searchInput.text.toString()) }
            .debounce(DEBOUNCE_MS)
            .map { it.trim() }
            .distinctUntilChanged()
            .collectLatest { query ->
                binding.buttonClear.isVisible = query.isNotEmpty()
                binding.textEmpty.isVisible = false
                if (query.length < SEARCH_MIN_QUERY_LENGTH) {
                    binding.progress.isVisible = false
                    adapter.submitList(emptyList())
                    return@collectLatest
                }
                binding.progress.isVisible = true
                var scrolled = false
                eventSearch.search(query, zoneId, userEmails, isFreeUser).collect { events ->
                    binding.progress.isVisible = false
                    val today = LocalDate.now(zoneId)
                    val items = toItems(events.orEmpty(), zoneId, today)
                    binding.textEmpty.isVisible = items.isEmpty()
                    binding.textEmpty.setText(if (events == null) R.string.tavu_search_error else R.string.tavu_search_none)
                    // later updates of the same search must not move the list
                    val scrollTo = if (scrolled || items.isEmpty()) null else scrollPosition(items, today)
                    if (scrollTo != null) scrolled = true
                    adapter.submitList(items) {
                        if (scrollTo != null && view != null) {
                            (binding.listResults.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(scrollTo, 0)
                        }
                    }
                }
            }
    }

    private fun toItems(events: List<UiEvent>, zoneId: ZoneId, today: LocalDate): List<ScheduleItem> {
        val items = mutableListOf<ScheduleItem>()
        var year: Int? = null
        events.groupBy { if (it.isAllDay) it.dateStart.toLocalDate() else it.dateStart.withZoneSameInstant(zoneId).toLocalDate() }
            .toSortedMap()
            .forEach { (date, dayEvents) ->
                if (date.year != year) {
                    year = date.year
                    items += ScheduleItem.YearHeader(date.year)
                }
                val sorted = dayEvents.sortedWith(compareBy({ !it.isAllDay }, { it.dateStart.toInstant() }))
                items += ScheduleItem.Day(date, sorted, isToday = date == today, nowLineIndex = null)
            }
        return items
    }

    /** The first day from today on, with its year header; without one the end of the list. */
    private fun scrollPosition(items: List<ScheduleItem>, today: LocalDate): Int {
        val index = items.indexOfFirst { it is ScheduleItem.Day && !it.date.isBefore(today) }
        return when {
            index < 0 -> items.lastIndex
            items[index - 1] is ScheduleItem.YearHeader -> index - 1
            else -> index
        }
    }

    private fun showDownload(info: WorkInfo?) {
        val text = when (info?.state) {
            WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> getString(
                R.string.tavu_search_loading,
                info.progress.getInt(FetchCalendarsWorker.PROGRESS_KEY_PROGRESS_PERCENTAGE, 0)
            )
            WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> getString(R.string.tavu_search_incomplete)
            else -> null
        }
        binding.textDownload.text = text
        binding.textDownload.isVisible = text != null
    }

    private fun openDetails(event: UiEvent) {
        requireActivity().clearFocusAndHideKeyboard(view)
        findNavController().navigate(Navigation.Deeplink.toEventDetails(event.id, event.calendarId, event.occurrenceNumber))
    }

    private companion object {
        const val DEBOUNCE_MS = 300L
    }
}
