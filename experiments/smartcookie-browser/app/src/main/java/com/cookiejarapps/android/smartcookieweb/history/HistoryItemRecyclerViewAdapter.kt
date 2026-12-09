package com.cookiejarapps.android.smartcookieweb.history

import android.content.Context
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.HistoryDayHeaderBinding
import com.cookiejarapps.android.smartcookieweb.databinding.HistoryListItemBinding
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.TimeZone
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.support.ktx.kotlin.tryGetHostFromUrl

internal class HistoryItemRecyclerViewAdapter(
    context: Context,
    private val onOpen: (VisitInfo) -> Unit,
    private val onMenu: (VisitInfo) -> Unit,
) : ListAdapter<HistoryRow, RecyclerView.ViewHolder>(Diff) {
    private val dayFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(context.resources.configuration.locales[0])
    private val timeFormat = DateFormat.getTimeFormat(context)

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is HistoryRow.Day -> TYPE_DAY
        is HistoryRow.Entry -> TYPE_ENTRY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_DAY) {
            DayHolder(HistoryDayHeaderBinding.inflate(inflater, parent, false))
        } else {
            EntryHolder(HistoryListItemBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is HistoryRow.Day -> with((holder as DayHolder).binding.root) {
                when (row.label) {
                    HistoryRow.DayLabel.TODAY -> setText(R.string.jian_history_today)
                    HistoryRow.DayLabel.YESTERDAY -> setText(R.string.jian_history_yesterday)
                    HistoryRow.DayLabel.DATE -> text = dayFormat.format(row.date)
                }
            }
            is HistoryRow.Entry -> bindVisit(holder as EntryHolder, row)
        }
    }

    private fun bindVisit(holder: EntryHolder, row: HistoryRow.Entry) {
        val visit = row.visit
        val title = visit.displayTitle()
        with(holder.binding) {
            historyTitle.text = title
            historyUrl.text = visit.url.tryGetHostFromUrl()?.takeIf { it.isNotBlank() } ?: visit.url
            timeFormat.timeZone = TimeZone.getTimeZone(row.zone)
            historyTime.text = timeFormat.format(Date(visit.visitTime))
            val menuName = root.context.getString(R.string.jian_history_more, title)
            historyMore.contentDescription = menuName
            historyMore.tooltipText = menuName
            root.setOnClickListener { onOpen(visit) }
            root.setOnLongClickListener {
                onMenu(visit)
                true
            }
            historyMore.setOnClickListener { onMenu(visit) }
        }
    }

    private class DayHolder(val binding: HistoryDayHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        init {
            ViewCompat.setAccessibilityHeading(binding.root, true)
        }
    }

    private class EntryHolder(val binding: HistoryListItemBinding) : RecyclerView.ViewHolder(binding.root)

    private object Diff : DiffUtil.ItemCallback<HistoryRow>() {
        override fun areItemsTheSame(oldItem: HistoryRow, newItem: HistoryRow): Boolean = when {
            oldItem is HistoryRow.Day && newItem is HistoryRow.Day -> oldItem.date == newItem.date
            oldItem is HistoryRow.Entry && newItem is HistoryRow.Entry ->
                oldItem.visit.url == newItem.visit.url && oldItem.visit.visitTime == newItem.visit.visitTime &&
                    oldItem.visit.visitType == newItem.visit.visitType
            else -> false
        }

        override fun areContentsTheSame(oldItem: HistoryRow, newItem: HistoryRow) = oldItem == newItem
    }

    private companion object {
        const val TYPE_DAY = 0
        const val TYPE_ENTRY = 1
    }
}

internal fun VisitInfo.displayTitle(): String =
    title?.takeIf { it.isNotBlank() } ?: url.tryGetHostFromUrl()?.takeIf { it.isNotBlank() } ?: url
