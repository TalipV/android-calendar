package me.proton.android.calendar.tavu.tasks

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.proton.android.calendar.R
import me.proton.android.calendar.common.Navigation
import me.proton.android.calendar.common.utils.ICalUtilsImpl
import me.proton.android.calendar.databinding.TavuFragmentTaskListBinding
import me.proton.android.calendar.domain.Logger
import me.proton.android.calendar.presentation.calendar.viewModel.CalendarViewModel
import me.proton.android.calendar.presentation.main.fragment.BaseDialogFragment
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * TAVU: "Tasks" screen, like Google Calendar's: all open tasks by date and the completed ones
 * below. Opened from the check button of the calendar's toolbar. Not the "Pending tasks" screen,
 * which shows only the open tasks of the last days.
 */
@AndroidEntryPoint
class TaskListFragment : BaseDialogFragment<TavuFragmentTaskListBinding>() {

    override val TAG = "TavuTaskListFragment"
    override val layoutResourceId = R.layout.tavu_fragment_task_list
    override val isScrollable = false

    @Inject
    lateinit var taskService: TaskService

    @Inject
    lateinit var taskListLoader: TaskListLoader

    @Inject
    lateinit var logger: Logger

    private val calendarViewModel: CalendarViewModel by activityViewModels()

    private lateinit var adapter: TaskListAdapter

    private var tasks: TaskListLoader.Tasks? = null
    private var completedExpanded = false
    private var fetchStarted = false
    private var fetchError: String? = null

    /** Ticked rows show their new state at once, until the stored task has it too. */
    private val toggled = mutableMapOf<String, Boolean>()

    override fun getViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
        TavuFragmentTaskListBinding.inflate(inflater, container, false)

    override fun onToolbarCreated(toolbar: Toolbar) {
        toolbar.findViewById<TextView>(R.id.dialog_toolbar_title).text = getString(R.string.tavu_tasks)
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

        adapter = TaskListAdapter(
            onTaskClick = { task ->
                findNavController().navigate(
                    Navigation.Deeplink.toEventDetails(task.eventId, task.calendarId, task.occurrenceNumber)
                )
            },
            onTaskToggle = { toggle(it) },
            onCompletedClick = {
                completedExpanded = !completedExpanded
                render()
            }
        )
        binding.listTasks.layoutManager = LinearLayoutManager(requireContext())
        binding.listTasks.itemAnimator = null
        binding.listTasks.adapter = adapter
        fetchStarted = false
        render()

        viewLifecycleOwner.lifecycleScope.launch {
            val zoneId = calendarViewModel.getTimeZoneId() ?: ZoneId.systemDefault()
            adapter.zoneId = zoneId
            adapter.is24Hour = calendarViewModel.timeFormatIs24Hour(requireContext())
            binding.buttonNewTask.setOnClickListener {
                findNavController().navigate(
                    Navigation.Deeplink.toTaskCreate(
                        LocalDate.now(zoneId),
                        ICalUtilsImpl.generateEventStart(zoneId).toLocalTime()
                    )
                )
            }

            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                taskListLoader.tasks(zoneId).collect { result ->
                    tasks = result
                    result.items.forEach { if (toggled[it.eventId] == it.done) toggled.remove(it.eventId) }
                    render()
                    if (result.complete) fetchMissing(zoneId, result.items.map { it.calendarId }.toSet())
                }
            }
        }
    }

    /** Once the stored tasks are known; runs quietly while the list is already usable. */
    private fun fetchMissing(zoneId: ZoneId, taskCalendarIds: Set<String>) {
        if (fetchStarted) return
        fetchStarted = true
        viewLifecycleOwner.lifecycleScope.launch {
            fetchError = try {
                taskListLoader.fetchMissing(zoneId, taskCalendarIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e("TAVU task list: download failed", e)
                e.toString()
            }
            render()
        }
    }

    private fun toggle(task: TaskItem) {
        // recurring tasks cannot be ticked off; the service reports that, the row stays as it is
        if (!task.isRecurring) {
            toggled[task.eventId] = !task.done
            render()
        }
        taskService.setDoneInBackground(task.eventId, task.calendarId, !task.done, onError = {
            toggled.remove(task.eventId)
            if (view != null) render()
        })
    }

    private fun render() {
        val items = tasks?.items.orEmpty().map { it.copy(done = toggled[it.eventId] ?: it.done) }
        val (done, open) = items.partition { it.done }
        val byDate = compareBy<TaskItem>({ it.start.toInstant() }, { it.title })
        val rows = mutableListOf<TaskListAdapter.Row>()
        val sortedOpen = open.sortedWith(byDate)
        sortedOpen.forEachIndexed { index, item ->
            rows += TaskListAdapter.Row.Task(item, isFirst = index == 0, isLast = index == sortedOpen.lastIndex)
        }
        if (done.isNotEmpty()) {
            rows += TaskListAdapter.Row.Completed(done.size, completedExpanded)
            if (completedExpanded) {
                // newest first
                val sortedDone = done.sortedWith(byDate).reversed()
                sortedDone.forEachIndexed { index, item ->
                    rows += TaskListAdapter.Row.Task(item, isFirst = false, isLast = index == sortedDone.lastIndex)
                }
            }
        }
        adapter.submitList(rows)

        // only while the stored tasks are read; the download afterwards adds tasks without a bar
        val loading = tasks?.complete != true
        binding.progress.isVisible = loading
        binding.textError.isVisible = fetchError != null
        binding.textError.text = getString(R.string.tavu_tasks_incomplete, fetchError.orEmpty())
        binding.textEmpty.isVisible = !loading && rows.isEmpty()
    }
}
