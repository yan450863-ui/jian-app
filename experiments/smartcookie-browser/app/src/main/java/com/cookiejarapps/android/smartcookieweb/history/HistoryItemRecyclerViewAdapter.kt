package com.cookiejarapps.android.smartcookieweb.history

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.HistoryListItemBinding
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.support.ktx.kotlin.tryGetHostFromUrl
import java.text.DateFormat
import java.util.Date

internal class HistoryItemRecyclerViewAdapter(
    private val onOpen: (VisitInfo) -> Unit,
    private val onMenu: (VisitInfo) -> Unit,
) : ListAdapter<VisitInfo, HistoryItemRecyclerViewAdapter.ViewHolder>(Diff) {
    private val dateFormat = DateFormat.getDateTimeInstance()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(HistoryListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val visit = getItem(position)
        val title = visit.displayTitle()
        with(holder.binding) {
            historyTitle.text = title
            historyUrl.text = visit.url
            historyTime.text = dateFormat.format(Date(visit.visitTime))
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

    class ViewHolder(val binding: HistoryListItemBinding) : RecyclerView.ViewHolder(binding.root)

    private object Diff : DiffUtil.ItemCallback<VisitInfo>() {
        override fun areItemsTheSame(oldItem: VisitInfo, newItem: VisitInfo): Boolean =
            oldItem.url == newItem.url && oldItem.visitTime == newItem.visitTime && oldItem.visitType == newItem.visitType

        override fun areContentsTheSame(oldItem: VisitInfo, newItem: VisitInfo) = oldItem == newItem
    }
}

internal fun VisitInfo.displayTitle(): String =
    title?.takeIf { it.isNotBlank() } ?: url.tryGetHostFromUrl()?.takeIf { it.isNotBlank() } ?: url
