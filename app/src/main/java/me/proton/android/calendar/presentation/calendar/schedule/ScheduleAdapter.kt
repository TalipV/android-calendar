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
import me.proton.android.calendar.common.utils.AndroidUtils.getColorFromAttr
import me.proton.android.calendar.common.utils.DateTimeUtilsImpl.formatDayOfWeek
import me.proton.android.calendar.common.utils.DateTimeUtilsImpl.formatTime
import me.proton.android.calendar.common.utils.EventUtilsImpl.formatFullDayCounter
import me.proton.android.calendar.databinding.TavuItemScheduleMonthBinding
import me.proton.android.calendar.databinding.TavuItemScheduleRowBinding
import me.proton.android.calendar.databinding.TavuItemScheduleWeekBinding
import me.proton.android.calendar.domain.model.Event
import me.proton.android.calendar.domain.model.UiEvent
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * TAVU: adapter of the schedule view (see [ScheduleItemsBuilder]).
 */
class ScheduleAdapter(
    private val onEventClick: (UiEvent) -> Unit
) : ListAdapter<ScheduleItem, RecyclerView.ViewHolder>(DIFF) {

    var timeZoneId: String = "UTC"
    var is24Hour: Boolean = true

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is ScheduleItem.MonthHeader -> TYPE_MONTH
        is ScheduleItem.WeekHeader -> TYPE_WEEK
        else -> TYPE_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_MONTH -> MonthViewHolder(TavuItemScheduleMonthBinding.inflate(inflater, parent, false))
            TYPE_WEEK -> WeekViewHolder(TavuItemScheduleWeekBinding.inflate(inflater, parent, false))
            else -> RowViewHolder(TavuItemScheduleRowBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ScheduleItem.MonthHeader -> (holder as MonthViewHolder).bind(item)
            is ScheduleItem.WeekHeader -> (holder as WeekViewHolder).bind(item)
            else -> (holder as RowViewHolder).bind(item)
        }
    }

    class MonthViewHolder(private val binding: TavuItemScheduleMonthBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleItem.MonthHeader) {
            val locale = Locale.getDefault()
            val monthName = item.month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
                .replaceFirstChar { it.titlecase(locale) }
            binding.textMonth.text = "$monthName ${item.month.year}"
        }
    }

    class WeekViewHolder(private val binding: TavuItemScheduleWeekBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleItem.WeekHeader) {
            val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
            binding.textWeek.text =
                if (item.date.month == item.weekEnd.month) "${item.date.dayOfMonth}–${item.weekEnd.format(dayMonth)}"
                else "${item.date.format(dayMonth)} – ${item.weekEnd.format(dayMonth)}"
        }
    }

    inner class RowViewHolder(private val binding: TavuItemScheduleRowBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleItem) {
            val context = binding.root.context
            val (showDayLabel, isToday) = when (item) {
                is ScheduleItem.EventRow -> item.showDayLabel to item.isToday
                is ScheduleItem.NowLine -> item.showDayLabel to true
                else -> true to true // EmptyDay is only used for today
            }

            // Day label (weekday + day number), only on the first row of a day
            binding.dayLabel.visibility = if (showDayLabel) View.VISIBLE else View.INVISIBLE
            binding.textWeekday.text = item.date.formatDayOfWeek(short = true)
            binding.textDayNumber.text = item.date.dayOfMonth.toString()
            val accent = context.getColorFromAttr(R.attr.proton_text_accent)
            if (isToday) {
                binding.textWeekday.setTextColor(accent)
                binding.textDayNumber.setBackgroundResource(R.drawable.tavu_schedule_circle)
                binding.textDayNumber.backgroundTintList = ColorStateList.valueOf(accent)
                binding.textDayNumber.setTextColor(ContextCompat.getColor(context, R.color.text_on_calendar_color))
            } else {
                binding.textWeekday.setTextColor(ContextCompat.getColor(context, R.color.text_weak))
                binding.textDayNumber.background = null
                binding.textDayNumber.setTextColor(ContextCompat.getColor(context, R.color.text_norm))
            }
            // A new day starts with some space above
            binding.rowRoot.setPadding(0, dp(if (showDayLabel) 12 else 3), 0, dp(3))

            binding.eventChip.visibility = if (item is ScheduleItem.EventRow) View.VISIBLE else View.GONE
            binding.textEmpty.visibility = if (item is ScheduleItem.EmptyDay) View.VISIBLE else View.GONE
            binding.nowLine.visibility = if (item is ScheduleItem.NowLine) View.VISIBLE else View.GONE

            when (item) {
                is ScheduleItem.EventRow -> bindEvent(item)
                is ScheduleItem.NowLine -> {
                    val lineColor = ContextCompat.getColor(context, R.color.text_norm)
                    binding.nowLineBar.setBackgroundColor(lineColor)
                    binding.nowLineDot.backgroundTintList = ColorStateList.valueOf(lineColor)
                }
                else -> Unit
            }
        }

        private fun bindEvent(item: ScheduleItem.EventRow) {
            val event = item.event
            val decrypted = event.decryptionStatus == Event.DecryptionStatus.Success

            binding.textTitle.text =
                if (decrypted && !event.isSkeleton) event.summary?.takeIf { it.isNotBlank() } ?: "–"
                else UiEvent.SkeletonTitle
            binding.eventChip.backgroundTintList = ColorStateList.valueOf(Color.parseColor(event.displayColor))

            val subtitle = when {
                !event.spansSingleDay() -> event.formatFullDayCounter(item.date)
                event.isAllDay -> null
                else -> "${event.dateStart.formatTime(timeZoneId, is24Hour)}–${event.dateEnd.formatTime(timeZoneId, is24Hour)}"
            }
            binding.textSubtitle.text = subtitle
            binding.textSubtitle.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE

            // Cancelled events: struck through and faded
            val cancelled = decrypted && event.isCancelled()
            binding.textTitle.setStrikeThrough(cancelled)
            binding.textSubtitle.setStrikeThrough(cancelled)
            binding.eventChip.alpha = if (cancelled) 0.5f else 1f

            binding.eventChip.setOnClickListener { onEventClick(event) }
        }

        private fun TextView.setStrikeThrough(on: Boolean) {
            paintFlags = if (on) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }

        private fun dp(value: Int) = (value * binding.root.resources.displayMetrics.density).toInt()
    }

    private companion object {
        const val TYPE_MONTH = 0
        const val TYPE_WEEK = 1
        const val TYPE_ROW = 2

        val DIFF = object : DiffUtil.ItemCallback<ScheduleItem>() {
            override fun areItemsTheSame(oldItem: ScheduleItem, newItem: ScheduleItem) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: ScheduleItem, newItem: ScheduleItem) = oldItem == newItem
        }
    }
}
