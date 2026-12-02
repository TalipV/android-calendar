package me.proton.android.calendar.tavu.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import me.proton.android.calendar.R
import me.proton.android.calendar.common.EventEditDeleteOption
import me.proton.android.calendar.databinding.TavuFragmentTaskEditorBinding
import me.proton.android.calendar.domain.usecase.UseCase
import me.proton.android.calendar.presentation.calendar.viewModel.CalendarViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

/**
 * TAVU: editor of a task, laid out like Google Calendar's task editor (title, all-day, date and
 * time, details). Opens for a new task or an existing one (then also "Mark completed" and
 * "Delete").
 */
@AndroidEntryPoint
class TaskEditorFragment : DialogFragment() {

    @Inject
    lateinit var taskService: TaskService

    private val calendarViewModel: CalendarViewModel by activityViewModels()

    private var _binding: TavuFragmentTaskEditorBinding? = null
    private val binding get() = _binding!!

    private var eventId: String? = null
    private var calendarId: String? = null
    private var date: LocalDate = LocalDate.now()
    private var time: LocalTime? = null
    private var lastTime: LocalTime = LocalTime.of(9, 0)
    private var done = false
    private var saving = false

    override fun getTheme(): Int = R.style.AppFullscreenDialogTheme

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        eventId = args.getString(ARG_EVENT_ID)
        calendarId = args.getString(ARG_CALENDAR_ID)
        date = LocalDate.ofEpochDay(args.getLong(ARG_DATE, LocalDate.now().toEpochDay()))
        // new task: next full hour today, 09:00 on other days (like Google)
        val now = LocalTime.now()
        lastTime = if (date == LocalDate.now() && now.hour < 23) LocalTime.of(now.hour + 1, 0) else LocalTime.of(9, 0)
        time = lastTime
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = TavuFragmentTaskEditorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.buttonClose.setOnClickListener { dismiss() }
        binding.buttonSave.setOnClickListener { save() }
        binding.rowAllDay.setOnClickListener {
            time = if (time == null) lastTime else null
            render()
        }
        binding.textDate.setOnClickListener { pickDate() }
        binding.textTime.setOnClickListener { pickTime() }

        val id = eventId
        val calId = calendarId
        if (id != null && calId != null) {
            binding.buttonDone.visibility = View.VISIBLE
            binding.buttonDelete.visibility = View.VISIBLE
            binding.buttonDone.setOnClickListener { toggleDone(id, calId) }
            binding.buttonDelete.setOnClickListener { delete(id, calId) }
            lifecycleScope.launch {
                val task = taskService.load(id, calId)
                if (task == null) {
                    dismiss()
                    return@launch
                }
                binding.editTitle.setText(task.title)
                binding.editDetails.setText(task.details.orEmpty())
                date = task.date
                time = task.time
                task.time?.let { lastTime = it }
                done = task.done
                render()
            }
        } else {
            binding.editTitle.requestFocus()
        }
        render()
    }

    private fun render() {
        binding.switchAllDay.isChecked = time == null
        binding.textDate.text = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        binding.textTime.visibility = if (time == null) View.INVISIBLE else View.VISIBLE
        binding.textTime.text = time?.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        binding.buttonDone.setText(if (done) R.string.tavu_task_mark_open else R.string.tavu_task_mark_done)
    }

    private fun pickDate() {
        DatePickerDialog(requireContext(), { _, year, month, day ->
            date = LocalDate.of(year, month + 1, day)
            render()
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }

    private fun pickTime() {
        val current = time ?: lastTime
        TimePickerDialog(requireContext(), { _, hour, minute ->
            time = LocalTime.of(hour, minute)
            lastTime = time!!
            render()
        }, current.hour, current.minute, DateFormat.is24HourFormat(requireContext())).show()
    }

    private fun currentTask() = TaskService.TaskData(
        title = binding.editTitle.text.toString().trim(),
        details = binding.editDetails.text.toString().trim().ifEmpty { null },
        date = date,
        time = time,
        done = done
    )

    private fun save() {
        if (saving) return
        val task = currentTask()
        if (task.title.isEmpty()) {
            binding.editTitle.requestFocus()
            return
        }
        runSaving {
            val id = eventId
            val calId = calendarId
            if (id != null && calId != null) taskService.update(id, calId, task) else taskService.create(task)
        }
    }

    private fun toggleDone(id: String, calId: String) {
        done = !done
        runSaving { taskService.update(id, calId, currentTask()) }
    }

    private fun delete(id: String, calId: String) {
        runSaving {
            calendarViewModel.handleDeleteEvent(id, calId, EventEditDeleteOption.ALL_EVENTS) is UseCase.Result.Success<*>
        }
    }

    private fun runSaving(action: suspend () -> Boolean) {
        saving = true
        binding.buttonSave.alpha = 0.5f
        lifecycleScope.launch {
            val ok = action()
            if (ok) {
                dismiss()
            } else {
                saving = false
                _binding?.buttonSave?.alpha = 1f
                Toast.makeText(requireContext(), R.string.tavu_task_save_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val TAG = "TavuTaskEditor"
        private const val ARG_EVENT_ID = "eventId"
        private const val ARG_CALENDAR_ID = "calendarId"
        private const val ARG_DATE = "date"

        fun showNew(fragmentManager: FragmentManager, date: LocalDate) {
            TaskEditorFragment().apply {
                arguments = Bundle().apply { putLong(ARG_DATE, date.toEpochDay()) }
            }.show(fragmentManager, TAG)
        }

        fun showExisting(fragmentManager: FragmentManager, eventId: String, calendarId: String) {
            TaskEditorFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_EVENT_ID, eventId)
                    putString(ARG_CALENDAR_ID, calendarId)
                }
            }.show(fragmentManager, TAG)
        }
    }
}
