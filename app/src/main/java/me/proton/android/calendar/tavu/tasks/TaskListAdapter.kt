package me.proton.android.calendar.tavu.tasks

import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import me.proton.android.calendar.R
import me.proton.android.calendar.common.utils.DateTimeUtilsImpl.formatTime
import me.proton.android.calendar.databinding.TavuItemTaskBinding
import me.proton.android.calendar.databinding.TavuItemTasksCompletedBinding
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** TAVU: rows of the task list: a card with the open tasks and a card with the completed ones. */
class TaskListAdapter(
    private val onTaskClick: (TaskItem) -> Unit,
    private val onTaskToggle: (TaskItem) -> Unit,
    private val onCompletedClick: () -> Unit
) : ListAdapter<TaskListAdapter.Row, RecyclerView.ViewHolder>(DIFF) {

    sealed class Row {
        /** [isFirst] / [isLast]: rounded corners of the card. */
        data class Task(val item: TaskItem, val isFirst: Boolean, val isLast: Boolean) : Row()
        data class Completed(val count: Int, val expanded: Boolean) : Row()
    }

    var zoneId: ZoneId = ZoneId.systemDefault()
    var is24Hour: Boolean = true

    override fun getItemViewType(position: Int) = if (getItem(position) is Row.Task) TYPE_TASK else TYPE_COMPLETED

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_TASK) TaskViewHolder(TavuItemTaskBinding.inflate(inflater, parent, false))
        else CompletedViewHolder(TavuItemTasksCompletedBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is Row.Task -> (holder as TaskViewHolder).bind(row)
            is Row.Completed -> (holder as CompletedViewHolder).bind(row)
        }
    }

    inner class TaskViewHolder(private val binding: TavuItemTaskBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: Row.Task) {
            val context = binding.root.context
            val item = row.item
            binding.root.setCard(row.isFirst, row.isLast)

            binding.textTitle.text = item.title
            binding.textTitle.setStrikeThrough(item.done)
            binding.taskCheck.setImageResource(if (item.done) R.drawable.tavu_ic_task_done else R.drawable.tavu_ic_task_open)
            binding.taskCheck.contentDescription =
                context.getString(if (item.done) R.string.tavu_task_mark_open else R.string.tavu_task_mark_done)

            val date = item.start.withZoneSameInstant(zoneId).toLocalDate()
            val today = LocalDate.now(zoneId)
            val pattern = if (date.year == today.year) "EEE, d MMM" else "EEE, d MMM yyyy"
            binding.textDate.text = listOfNotNull(
                date.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault())),
                if (item.isAllDay) null else item.start.formatTime(zoneId.id, is24Hour)
            ).joinToString(", ")
            val overdue = !item.done && date.isBefore(today)
            val color = ContextCompat.getColor(context, if (overdue) R.color.notification_error else R.color.text_weak)
            binding.textDate.setTextColor(color)
            binding.iconDate.imageTintList = ColorStateList.valueOf(color)

            binding.taskCheck.setOnClickListener { onTaskToggle(item) }
            binding.root.setOnClickListener { onTaskClick(item) }
        }
    }

    inner class CompletedViewHolder(private val binding: TavuItemTasksCompletedBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: Row.Completed) {
            binding.root.setCard(isFirst = true, isLast = !row.expanded)
            binding.textCompleted.text = binding.root.context.getString(R.string.tavu_tasks_completed, row.count)
            binding.iconExpand.rotation = if (row.expanded) 180f else 0f
            binding.root.setOnClickListener { onCompletedClick() }
        }
    }

    private fun View.setCard(isFirst: Boolean, isLast: Boolean) {
        val density = resources.displayMetrics.density
        val top = if (isFirst) 16 * density else 0f
        val bottom = if (isLast) 16 * density else 0f
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.background_secondary))
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        }
        updateLayoutParams<RecyclerView.LayoutParams> { topMargin = if (isFirst) (8 * density).toInt() else 0 }
    }

    private fun TextView.setStrikeThrough(on: Boolean) {
        paintFlags = if (on) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
    }

    private companion object {
        const val TYPE_TASK = 0
        const val TYPE_COMPLETED = 1

        val DIFF = object : DiffUtil.ItemCallback<Row>() {
            override fun areItemsTheSame(oldItem: Row, newItem: Row) =
                if (oldItem is Row.Task && newItem is Row.Task)
                    oldItem.item.eventId == newItem.item.eventId && oldItem.item.calendarId == newItem.item.calendarId
                else oldItem is Row.Completed && newItem is Row.Completed

            override fun areContentsTheSame(oldItem: Row, newItem: Row) = oldItem == newItem
        }
    }
}
