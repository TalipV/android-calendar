package me.proton.android.calendar.tavu.tasks

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import me.proton.android.calendar.R
import me.proton.android.calendar.common.Navigation
import me.proton.android.calendar.common.utils.AndroidUtils.displaySnackBar
import me.proton.android.calendar.databinding.TavuFragmentPendingTasksBinding
import me.proton.android.calendar.domain.CalendarsRepository
import me.proton.android.calendar.domain.usecase.DecryptionPriority
import me.proton.android.calendar.presentation.calendar.schedule.ScheduleAdapter
import me.proton.android.calendar.presentation.calendar.schedule.ScheduleItem
import me.proton.android.calendar.presentation.calendar.viewModel.CalendarViewModel
import me.proton.android.calendar.presentation.main.fragment.BaseDialogFragment
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * TAVU: "Pending tasks" screen, like Google Calendar's: the open tasks of the last
 * [PENDING_TASK_DAYS] days, newest first. Opened from the "N pending tasks" row of the schedule
 * view and of the widget.
 */
@AndroidEntryPoint
class PendingTasksFragment : BaseDialogFragment<TavuFragmentPendingTasksBinding>() {

    override val TAG = "TavuPendingTasksFragment"
    override val layoutResourceId = R.layout.tavu_fragment_pending_tasks
    override val navigateUp = false
    override val isScrollable = false

    @Inject
    lateinit var taskService: TaskService

    private val calendarViewModel: CalendarViewModel by activityViewModels()

    private lateinit var adapter: ScheduleAdapter

    override fun getViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
        TavuFragmentPendingTasksBinding.inflate(inflater, container, false)

    override fun onToolbarCreated(toolbar: Toolbar) {
        toolbar.title = getString(R.string.tavu_pending_tasks_title)
    }

    override fun onBackPressedCustom() {
        close()
    }

    override fun onNavigationIconClicked(): Boolean {
        close()
        return true
    }

    private fun close() {
        if (!findNavController().navigateUp()) dismiss()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.textRange.text = getString(R.string.tavu_pending_tasks_range, PENDING_TASK_DAYS)
        adapter = ScheduleAdapter(
            onEventClick = {},
            onTaskClick = { task ->
                findNavController().navigate(Navigation.Deeplink.toEventDetails(task.id, task.calendarId, task.occurrenceNumber))
            },
            onTaskToggle = { task ->
                lifecycleScope.launch {
                    val error = taskService.setDone(task.id, task.calendarId, !TaskTitle.isDone(task.summary))
                    if (error != null) requireActivity().displaySnackBar(getString(R.string.tavu_task_save_error, error))
                }
            }
        ).apply { monthLabels = true }
        binding.listPending.layoutManager = LinearLayoutManager(requireContext())
        binding.listPending.itemAnimator = null
        binding.listPending.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            val zoneId = calendarViewModel.getTimeZoneId() ?: ZoneId.systemDefault()
            adapter.timeZoneId = zoneId.id
            adapter.is24Hour = calendarViewModel.timeFormatIs24Hour(requireContext())
            val today = LocalDate.now(zoneId)

            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                calendarViewModel.getUiEventsLookupFlow(
                    today.minusDays(PENDING_TASK_DAYS.toLong()),
                    today.minusDays(1),
                    zoneId.id,
                    priority = DecryptionPriority.Visible
                ).collect { result ->
                    if (result !is CalendarsRepository.GetEventsResult.Success || result.isSkeleton) return@collect
                    // one row per day, newest day first (like Google)
                    val days = result.events
                        .filter { TaskTitle.isTask(it.summary) && !TaskTitle.isDone(it.summary) }
                        .groupBy { it.dateStart.withZoneSameInstant(zoneId).toLocalDate() }
                        .toSortedMap(compareByDescending { it })
                        .map { (date, tasks) ->
                            ScheduleItem.Day(date, tasks.sortedBy { it.dateStart }, isToday = false, nowLineIndex = null)
                        }
                    adapter.submitList(days)
                    binding.textEmpty.visibility = if (days.isEmpty() && result.fullyLoaded) View.VISIBLE else View.GONE
                }
            }
        }
    }

    companion object {
        /** Same reach as the schedule view and the widget. */
        const val PENDING_TASK_DAYS = 90
    }
}
