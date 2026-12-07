package me.proton.android.calendar.presentation.calendar.schedule

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import me.proton.android.calendar.R
import me.proton.android.calendar.common.utils.DateTimeUtilsImpl.formatTime
import me.proton.android.calendar.common.utils.EventUtilsImpl.formatFullDayCounter
import me.proton.android.calendar.common.utils.TavuColors
import me.proton.android.calendar.databinding.TavuItemScheduleDayBinding
import me.proton.android.calendar.databinding.TavuItemScheduleEventBinding
import me.proton.android.calendar.databinding.TavuItemScheduleMonthBinding
import me.proton.android.calendar.databinding.TavuItemSchedulePendingBinding
import me.proton.android.calendar.databinding.TavuItemScheduleWeekBinding
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.UiEvent
import me.proton.android.calendar.tavu.tasks.TaskTitle
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import me.proton.android.calendar.common.utils.TavuDuration

/**
 * TAVU: adapter of the schedule view (see [ScheduleItemsBuilder]). Looks like Google Calendar's
 * "Schedule" in the dark theme: day label on the left, events as blocks in the event color.
 */
class ScheduleAdapter(
    private val onEventClick: (UiEvent) -> Unit,
    private val onTaskClick: (UiEvent) -> Unit,
    private val onTaskToggle: (UiEvent) -> Unit,
    private val onPendingTasksClick: () -> Unit = {}
) : ListAdapter<ScheduleItem, RecyclerView.ViewHolder>(DIFF) {

    var timeZoneId: String = "UTC"
    var is24Hour: Boolean = true

    /** Day label shows the month ("Dec") instead of the weekday (pending tasks screen). */
    var monthLabels: Boolean = false

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is ScheduleItem.MonthHeader -> TYPE_MONTH
        is ScheduleItem.WeekHeader -> TYPE_WEEK
        is ScheduleItem.YearHeader -> TYPE_YEAR
        is ScheduleItem.Day -> TYPE_DAY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_MONTH -> MonthViewHolder(TavuItemScheduleMonthBinding.inflate(inflater, parent, false))
            TYPE_WEEK, TYPE_YEAR -> WeekViewHolder(TavuItemScheduleWeekBinding.inflate(inflater, parent, false))
            else -> DayViewHolder(TavuItemScheduleDayBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ScheduleItem.MonthHeader -> (holder as MonthViewHolder).bind(item)
            is ScheduleItem.WeekHeader -> (holder as WeekViewHolder).bind(item)
            is ScheduleItem.YearHeader -> (holder as WeekViewHolder).bind(item)
            is ScheduleItem.Day -> (holder as DayViewHolder).bind(item)
        }
    }

    class MonthViewHolder(private val binding: TavuItemScheduleMonthBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleItem.MonthHeader) {
            val locale = Locale.getDefault()
            // FULL, not FULL_STANDALONE: Android returns "12" for the stand-alone form in some locales
            val monthName = item.month.month.getDisplayName(TextStyle.FULL, locale)
                .replaceFirstChar { it.titlecase(locale) }
            binding.textMonth.text = "$monthName ${item.month.year}"
        }
    }

    class WeekViewHolder(private val binding: TavuItemScheduleWeekBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleItem.YearHeader) {
            binding.textWeek.text = item.year.toString()
        }

        fun bind(item: ScheduleItem.WeekHeader) {
            val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
            binding.textWeek.text =
                if (item.date.month == item.weekEnd.month) "${item.date.dayOfMonth}–${item.weekEnd.format(dayMonth)}"
                else "${item.date.format(dayMonth)} – ${item.weekEnd.format(dayMonth)}"
        }
    }

    inner class DayViewHolder(private val binding: TavuItemScheduleDayBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleItem.Day) {
            val context = binding.root.context

            // Day label: short weekday ("Wed") and day number; today: number in a light blue circle
            binding.textWeekday.text =
                (if (monthLabels) item.date.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                else item.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()))
                    .removeSuffix(".")
                    .replaceFirstChar { it.titlecase(Locale.getDefault()) }
            binding.textDayNumber.text = item.date.dayOfMonth.toString()
            if (item.isToday) {
                binding.textWeekday.setTextColor(ContextCompat.getColor(context, R.color.tavu_today_weekday))
                binding.textDayNumber.setBackgroundResource(R.drawable.tavu_schedule_circle)
                binding.textDayNumber.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(context, R.color.tavu_today_background))
                binding.textDayNumber.setTextColor(ContextCompat.getColor(context, R.color.tavu_today_text))
            } else {
                binding.textWeekday.setTextColor(ContextCompat.getColor(context, R.color.text_norm))
                binding.textDayNumber.background = null
                binding.textDayNumber.setTextColor(ContextCompat.getColor(context, R.color.text_norm))
            }

            // Events, "No events" or the now line
            val container = binding.eventsContainer
            container.removeAllViews()
            val inflater = LayoutInflater.from(context)
            // "N pending tasks" goes after the all-day/multi-day events at the top (like Google)
            val pendingIndex = item.events.indexOfFirst { !it.isAllDay && it.spansSingleDay() }
                .let { if (it == -1) item.events.size else it }
            item.events.forEachIndexed { index, event ->
                if (index == pendingIndex) addPending(inflater, container, item)
                if (index == item.nowLineIndex) inflater.inflate(R.layout.tavu_item_schedule_now, container, true)
                container.addView(eventView(inflater, container, event, item.date))
            }
            if (pendingIndex == item.events.size) addPending(inflater, container, item)
            if (item.isToday && item.events.isEmpty() && item.pendingTasks.isEmpty()) {
                val empty = TextView(context, null, 0, R.style.Text_Default_Weak)
                empty.text = context.getString(R.string.agenda_no_events)
                empty.setPadding(0, dp(8), 0, dp(8))
                container.addView(empty)
            }
            if (item.nowLineIndex != null && item.nowLineIndex >= item.events.size) {
                inflater.inflate(R.layout.tavu_item_schedule_now, container, true)
            }
        }

        private fun addPending(inflater: LayoutInflater, container: ViewGroup, item: ScheduleItem.Day) {
            if (item.pendingTasks.isEmpty()) return
            val row = TavuItemSchedulePendingBinding.inflate(inflater, container, true)
            val count = item.pendingTasks.size
            row.textPending.text = container.resources.getQuantityString(R.plurals.tavu_pending_tasks, count, count)
            row.textPending.setTextColor(ContextCompat.getColor(container.context, R.color.text_norm))
            row.root.setOnClickListener { onPendingTasksClick() }
        }

        private fun eventView(inflater: LayoutInflater, parent: ViewGroup, event: UiEvent, date: LocalDate, overdue: Boolean = false): View {
            val chip = TavuItemScheduleEventBinding.inflate(inflater, parent, false)
            val decrypted = event.decryptionStatus == Event.DecryptionStatus.Success && !event.isSkeleton
            if (decrypted && TaskTitle.isTask(event.summary)) {
                bindTask(chip, event, overdue)
                return chip.root
            }

            chip.textTitle.text =
                if (decrypted) event.summary?.takeIf { it.isNotBlank() } ?: "–"
                else UiEvent.SkeletonTitle
            chip.root.backgroundTintList = ColorStateList.valueOf(parseColor(event.displayColor))
            val textColor = TavuColors.textColorOn(event.displayColor)
            chip.textTitle.setTextColor(textColor)
            chip.textSubtitle.setTextColor(textColor)

            val subtitle = when {
                !event.spansSingleDay() -> event.formatFullDayCounter(date)
                event.isAllDay -> null
                // TAVU: with the faded length, "15:00–16:30 (1:30)"
                else -> TavuDuration.append(
                    "${event.dateStart.formatTime(timeZoneId, is24Hour)}–${event.dateEnd.formatTime(timeZoneId, is24Hour)}",
                    event.dateStart,
                    event.dateEnd,
                    textColor
                )
            }
            chip.textSubtitle.text = subtitle
            chip.textSubtitle.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE

            // Cancelled events: struck through and faded
            val cancelled = decrypted && event.isCancelled()
            chip.textTitle.setStrikeThrough(cancelled)
            chip.textSubtitle.setStrikeThrough(cancelled)
            chip.root.alpha = if (cancelled) 0.5f else 1f

            chip.root.setOnClickListener { onEventClick(event) }
            return chip.root
        }

        /** Task: Google task blue, check circle (tap = done/open), struck through when done. */
        private fun bindTask(chip: TavuItemScheduleEventBinding, event: UiEvent, overdue: Boolean) {
            val context = chip.root.context
            val done = TaskTitle.isDone(event.summary)
            val background = ContextCompat.getColor(context, R.color.tavu_task_background)
            chip.root.backgroundTintList = ColorStateList.valueOf(background)
            chip.taskCheck.visibility = View.VISIBLE
            chip.taskCheck.setImageResource(if (done) R.drawable.tavu_ic_task_done else R.drawable.tavu_ic_task_open)
            chip.taskCheck.imageTintList = ColorStateList.valueOf(Color.WHITE)
            chip.textBlock.setPaddingRelative(dp(6), dp(6), dp(12), dp(6))

            chip.textTitle.text = TaskTitle.display(event.summary)?.takeIf { it.isNotBlank() } ?: "–"
            chip.textTitle.setTextColor(Color.WHITE)
            chip.textSubtitle.setTextColor(Color.WHITE)
            val zone = java.time.ZoneId.of(timeZoneId)
            val time = if (event.isAllDay) null else event.dateStart.formatTime(timeZoneId, is24Hour)
            val subtitle = if (overdue) {
                val day = event.dateStart.withZoneSameInstant(zone).toLocalDate()
                    .format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault()))
                listOfNotNull(day, time).joinToString(", ")
            } else time
            chip.textSubtitle.text = subtitle
            chip.textSubtitle.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE

            chip.textTitle.setStrikeThrough(done)
            chip.textSubtitle.setStrikeThrough(done)
            chip.root.alpha = if (done) 0.6f else 1f

            chip.taskCheck.setOnClickListener {
                // show the new state at once; the real one follows when the server answered
                val nowDone = !done
                chip.taskCheck.setImageResource(if (nowDone) R.drawable.tavu_ic_task_done else R.drawable.tavu_ic_task_open)
                chip.textTitle.setStrikeThrough(nowDone)
                chip.textSubtitle.setStrikeThrough(nowDone)
                chip.root.alpha = if (nowDone) 0.6f else 1f
                onTaskToggle(event)
            }
            chip.root.setOnClickListener { onTaskClick(event) }
        }

        private fun parseColor(color: String) = runCatching { Color.parseColor(color) }.getOrDefault(Color.GRAY)

        private fun TextView.setStrikeThrough(on: Boolean) {
            paintFlags = if (on) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }

        private fun dp(value: Int) = (value * binding.root.resources.displayMetrics.density).toInt()
    }

    private companion object {
        const val TYPE_MONTH = 0
        const val TYPE_WEEK = 1
        const val TYPE_DAY = 2
        const val TYPE_YEAR = 3

        val DIFF = object : DiffUtil.ItemCallback<ScheduleItem>() {
            override fun areItemsTheSame(oldItem: ScheduleItem, newItem: ScheduleItem) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: ScheduleItem, newItem: ScheduleItem) = oldItem == newItem
        }
    }
}
