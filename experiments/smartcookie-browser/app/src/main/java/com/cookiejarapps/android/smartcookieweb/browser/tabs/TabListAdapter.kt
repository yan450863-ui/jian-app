package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.tabstray.TabViewHolder
import mozilla.components.browser.tabstray.TabsTray
import mozilla.components.browser.tabstray.TabsTrayStyling
import mozilla.components.concept.base.images.ImageLoader

// Function responsible for creating a `TabViewHolder` in the `TabsAdapter`.

typealias ViewHolderProvider = (ViewGroup) -> TabViewHolder

// Shows tab list in drawer
internal class TabListAdapter(
    thumbnailLoader: ImageLoader? = null,
    private val viewHolderProvider: ViewHolderProvider = { parent ->
        if(UserPreferences(parent.context).showTabsInGrid)
            TabGridViewHolder(
                LayoutInflater.from(parent.context).inflate(R.layout.tab_grid_item, parent, false),
                thumbnailLoader
            )
        else
            TabListViewHolder(
                LayoutInflater.from(parent.context).inflate(R.layout.tab_list_item, parent, false)
            )
    },
    private val styling: TabsTrayStyling = TabsTrayStyling(),
    private val delegate: TabsTray.Delegate,
) : ListAdapter<TabListAdapter.Row, TabViewHolder>(DiffCallback), TabsTray {

    private var tabs: List<TabSessionState> = emptyList()
    private var selectedTabId: String? = null
    private var query = TabSearchQuery("")
    private var homeTitle = ""
    private var privateGroup = false
    private var submittedRows: List<Row>? = null

    var onVisibleCountChanged: (Int) -> Unit = {}

    fun setPrivateGroup(isPrivate: Boolean) {
        if (privateGroup == isPrivate) return
        privateGroup = isPrivate
        submittedRows = null
        render()
    }

    fun search(text: String, localizedHomeTitle: String) {
        query = TabSearchQuery(text)
        homeTitle = localizedHomeTitle
        render(reportUnchanged = true)
    }

    fun matchesCurrentFilter(tab: TabSessionState): Boolean {
        if (tab.content.private != privateGroup) return false
        val title = if (tab.content.url == "about:homepage") homeTitle else tab.content.title
        return query.matches(title, tab.content.url)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabViewHolder {
        return viewHolderProvider.invoke(parent)
    }

    override fun onBindViewHolder(holder: TabViewHolder, position: Int) {
        val row = getItem(position)
        holder.bind(row.tab, row.selected, styling, delegate)
    }

    override fun onBindViewHolder(
        holder: TabViewHolder,
        position: Int,
        payloads: List<Any>
    ) {
        if (payloads.isNotEmpty() && payloads.all { it === SelectionChanged }) {
            holder.updateSelectedTabIndicator(getItem(position).selected)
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
        val rows = tabs.mapNotNull { tab ->
            if (matchesCurrentFilter(tab)) Row(tab, tab.id == selectedTabId) else null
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

    data class Row(val tab: TabSessionState, val selected: Boolean)

    private object SelectionChanged

    private object DiffCallback : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(oldItem: Row, newItem: Row) = oldItem.tab.id == newItem.tab.id

        override fun areContentsTheSame(oldItem: Row, newItem: Row) =
            oldItem.selected == newItem.selected && sameVisibleContent(oldItem, newItem)

        override fun getChangePayload(oldItem: Row, newItem: Row): Any? =
            if (sameVisibleContent(oldItem, newItem)) SelectionChanged else null

        private fun sameVisibleContent(oldItem: Row, newItem: Row): Boolean {
            val old = oldItem.tab.content
            val new = newItem.tab.content
            return old.title == new.title && old.url == new.url && old.icon === new.icon
        }
    }
}
