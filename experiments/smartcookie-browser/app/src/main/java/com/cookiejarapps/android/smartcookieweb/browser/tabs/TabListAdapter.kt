package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import com.cookiejarapps.android.smartcookieweb.R
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.tabstray.TabViewHolder
import mozilla.components.browser.tabstray.TabsTray
import mozilla.components.browser.tabstray.TabsTrayStyling
import mozilla.components.concept.base.images.ImageLoader

internal class TabListAdapter(
    private val thumbnailLoader: ImageLoader,
    showGrid: Boolean,
    private val styling: TabsTrayStyling = TabsTrayStyling(),
    private val delegate: TabsTray.Delegate,
    private val canOpenTabActions: (TabSessionState) -> Boolean,
    private val onOpenTabActions: (View, TabSessionState) -> Boolean,
) : ListAdapter<TabListAdapter.Row, TabViewHolder>(DiffCallback), TabsTray {

    private var tabs: List<TabSessionState> = emptyList()
    private var selectedTabId: String? = null
    private var taskTabId: String? = null
    private var suspendedTabIds: Set<String> = emptySet()
    private var keepAliveTabIds: Set<String> = emptySet()
    private var query = TabSearchQuery("")
    private var homeTitle = ""
    private var privateGroup = false
    private var submittedRows: List<Row>? = null
    var showsGrid = showGrid
        private set

    var onVisibleCountChanged: (Int) -> Unit = {}

    fun setPrivateGroup(isPrivate: Boolean) {
        if (privateGroup == isPrivate) return
        privateGroup = isPrivate
        submittedRows = null
        render()
    }

    fun setTaskTab(id: String?) {
        if (taskTabId == id) return
        taskTabId = id
        render()
    }

    fun setSuspendedTabs(ids: Set<String>) {
        if (suspendedTabIds == ids) return
        suspendedTabIds = ids
        render()
    }

    fun setKeepAliveTabs(ids: Set<String>) {
        if (keepAliveTabIds == ids) return
        keepAliveTabIds = ids
        render()
    }

    fun search(text: String, localizedHomeTitle: String) {
        query = TabSearchQuery(text)
        homeTitle = localizedHomeTitle
        render(reportUnchanged = true)
    }

    fun matchesCurrentFilter(tab: TabSessionState): Boolean =
        tab.content.private == privateGroup && query.matches(tab, homeTitle)

    fun confirmedSingleSearchResult(liveTabs: List<TabSessionState>): TabSessionState? =
        query.confirmedSingleResult(currentList.singleOrNull()?.tab, liveTabs, privateGroup, homeTitle)

    fun setGridMode(enabled: Boolean) {
        if (showsGrid == enabled) return
        showsGrid = enabled
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int) = if (showsGrid) R.layout.tab_grid_item else R.layout.tab_list_item

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return if (viewType == R.layout.tab_grid_item) TabGridViewHolder(view, thumbnailLoader) else TabListViewHolder(view)
    }

    override fun onBindViewHolder(holder: TabViewHolder, position: Int) {
        val row = getItem(position)
        when (holder) {
            is TabListViewHolder -> holder.keepAlive = row.keepAlive
            is TabGridViewHolder -> holder.keepAlive = row.keepAlive
        }
        holder.bind(row.tab, row.selected, styling, delegate)
        holder.itemView.bindTabDetail(row.site, row.task, row.suspended)
        ViewCompat.setStateDescription(holder.itemView, if (row.keepAlive) {
            holder.itemView.context.getString(R.string.jian_tab_keep_alive_enable)
        } else null)
        holder.itemView.bindTabActions(row.tab)
    }

    fun refreshTabActions(id: String) {
        currentList.indexOfFirst { it.tab.id == id }.takeIf { it >= 0 }?.let { notifyItemChanged(it, ActionsChanged) }
    }

    private fun View.bindTabActions(tab: TabSessionState) {
        val longClick = AccessibilityActionCompat.ACTION_LONG_CLICK
        if (!canOpenTabActions(tab)) {
            setOnLongClickListener(null)
            isLongClickable = false
            setOnContextClickListener(null)
            isContextClickable = false
            setOnKeyListener(null)
            ViewCompat.removeAccessibilityAction(this, longClick.id)
            return
        }

        setOnLongClickListener { onOpenTabActions(it, tab) }
        setOnContextClickListener { onOpenTabActions(it, tab) }
        setOnKeyListener { view, keyCode, event ->
            keyCode == KeyEvent.KEYCODE_F10 && event.isShiftPressed && event.action == KeyEvent.ACTION_DOWN &&
                (event.repeatCount > 0 || onOpenTabActions(view, tab))
        }
        ViewCompat.replaceAccessibilityAction(this, longClick, context.getString(R.string.jian_tabs_context_actions)) { view, _ ->
            view.performLongClick()
        }
    }

    override fun onBindViewHolder(
        holder: TabViewHolder,
        position: Int,
        payloads: List<Any>
    ) {
        if (payloads.isNotEmpty() && payloads.all { it === SelectionChanged }) {
            holder.updateSelectedTabIndicator(getItem(position).selected)
        } else if (payloads.isNotEmpty() && payloads.all { it === ActionsChanged }) {
            holder.itemView.bindTabActions(getItem(position).tab)
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun updateTabs(
        tabs: List<TabSessionState>,
        selectedTabId: String?
    ) {
        this.tabs = tabs
        this.selectedTabId = selectedTabId
        render()
    }

    private fun render(reportUnchanged: Boolean = false) {
        val visible = tabs.filter(::matchesCurrentFilter)
        val sites = tabSiteLabels(visible)
        val rows = visible.map { tab ->
            Row(tab, tab.id == selectedTabId, sites[tab.id], tab.id == taskTabId,
                !tab.content.private && tab.id in suspendedTabIds, !tab.content.private && tab.id in keepAliveTabIds)
        }
        val previous = submittedRows
        if (previous != null && previous.size == rows.size && rows.indices.all { index ->
                DiffCallback.areItemsTheSame(previous[index], rows[index]) &&
                    DiffCallback.areContentsTheSame(previous[index], rows[index])
            }
        ) {
            if (reportUnchanged && currentList == previous) onVisibleCountChanged(currentList.size)
            return
        }
        submittedRows = rows
        submitList(rows) { onVisibleCountChanged(rows.size) }
    }

    data class Row(val tab: TabSessionState, val selected: Boolean, val site: String?, val task: Boolean,
        val suspended: Boolean, val keepAlive: Boolean)

    private object SelectionChanged
    private object ActionsChanged

    private object DiffCallback : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(oldItem: Row, newItem: Row) = oldItem.tab.id == newItem.tab.id

        override fun areContentsTheSame(oldItem: Row, newItem: Row) =
            oldItem.selected == newItem.selected && sameVisibleContent(oldItem, newItem)

        override fun getChangePayload(oldItem: Row, newItem: Row): Any? =
            if (sameVisibleContent(oldItem, newItem)) SelectionChanged else null

        private fun sameVisibleContent(oldItem: Row, newItem: Row): Boolean {
            val old = oldItem.tab.content
            val new = newItem.tab.content
            return old.title == new.title && old.url == new.url && old.icon === new.icon && oldItem.site == newItem.site &&
                oldItem.task == newItem.task && oldItem.suspended == newItem.suspended &&
                oldItem.keepAlive == newItem.keepAlive && oldItem.tab.contextId == newItem.tab.contextId
        }
    }
}
