// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import mozilla.components.browser.state.state.TabSessionState

internal fun showTabOrderDialog(
    context: Context,
    tabs: List<TabSessionState>,
    onApply: (TabOrder) -> Unit,
): AlertDialog {
    val order = TabOrder(tabs.map { it.id })
    val sites = tabSiteLabels(tabs)
    val items = tabs.mapIndexed { index, tab ->
        val title = if (tab.content.url == "about:homepage") context.getString(R.string.homepage_title)
            else tab.content.title.ifBlank { tab.content.url }
        OrderRow(index.toLong(), title, sites[tab.id])
    }.toMutableList()
    lateinit var rows: OrderRows
    val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun isLongPressDragEnabled() = false
        override fun onMove(list: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder) =
            rows.move(from.bindingAdapterPosition, to.bindingAdapterPosition)
        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
    })
    val list = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        setPadding(0, dp(context, 4), 0, dp(context, 4))
        clipToPadding = false
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val dialog = MaterialAlertDialogBuilder(context)
        .setTitle(R.string.jian_tabs_sort)
        .setView(list)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.jian_tabs_sort_apply) { _, _ -> if (order.changed) onApply(order) }
        .create()
    rows = OrderRows(items, order, helper) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = order.changed
    }
    list.adapter = rows
    helper.attachToRecyclerView(list)
    dialog.setOnDismissListener { helper.attachToRecyclerView(null) }
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
    return dialog
}

private data class OrderRow(val stableId: Long, val title: String, val site: String?)

private class OrderRows(
    private val rows: MutableList<OrderRow>,
    private val order: TabOrder,
    private val helper: ItemTouchHelper,
    private val onChanged: () -> Unit,
) : RecyclerView.Adapter<OrderRows.Holder>() {
    init { setHasStableIds(true) }

    class Holder(
        row: LinearLayout,
        val title: TextView,
        val site: TextView,
        val handle: android.widget.ImageButton,
    ) : RecyclerView.ViewHolder(row)

    override fun getItemCount() = rows.size
    override fun getItemId(position: Int) = rows[position].stableId

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val row = LinearLayout(context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 56)
            setPaddingRelative(dp(context, 20), 0, dp(context, 8), 0)
        }
        val textColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(context).apply {
            setTextAppearance(android.R.style.TextAppearance_Material_Body1)
            setTextColor(JianChromeStyle.color(context, R.color.jian_browser_ink))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val site = TextView(context).apply {
            textSize = 12f
            setTextColor(JianChromeStyle.color(context, R.color.jian_browser_muted))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        textColumn.addView(title, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        textColumn.addView(site, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val grip = JianChromeStyle.icon(context, R.drawable.jian_ic_drag_handle, context.getString(R.string.jian_tabs_sort)) { }
        row.addView(grip, LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)))
        return Holder(row, title, site, grip).also { holder ->
            grip.setOnLongClickListener {
                if (holder.bindingAdapterPosition == RecyclerView.NO_POSITION) false else {
                    helper.startDrag(holder)
                    true
                }
            }
            grip.setOnClickListener {
                val position = holder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnClickListener
                val id = rows[position].stableId
                PopupMenu(context, grip).apply {
                    if (position > 0) menu.add(0, 1, 0, R.string.jian_tabs_sort_up)
                    if (position < rows.lastIndex) menu.add(0, 2, 1, R.string.jian_tabs_sort_down)
                    setOnMenuItemClickListener {
                        val current = rows.indexOfFirst { row -> row.stableId == id }
                        move(current, current + if (it.itemId == 1) -1 else 1)
                    }
                    show()
                }
            }
            ViewCompat.addAccessibilityAction(grip, context.getString(R.string.jian_tabs_sort_up)) { _, _ ->
                val index = holder.bindingAdapterPosition
                move(index, index - 1)
            }
            ViewCompat.addAccessibilityAction(grip, context.getString(R.string.jian_tabs_sort_down)) { _, _ ->
                val index = holder.bindingAdapterPosition
                move(index, index + 1)
            }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        val context = holder.handle.context
        val description = row.site?.let { context.getString(R.string.jian_tabs_title_with_site, row.title, it) }
        holder.title.text = row.title
        holder.title.maxLines = if (row.site == null) 2 else 1
        holder.title.contentDescription = description
        holder.site.text = row.site
        holder.site.isVisible = row.site != null
        val label = context.getString(R.string.jian_tabs_sort_handle, description ?: row.title)
        holder.handle.contentDescription = label
        holder.handle.tooltipText = label
    }

    fun move(from: Int, to: Int): Boolean {
        if (!order.move(from, to)) return false
        rows.add(to, rows.removeAt(from))
        notifyItemMoved(from, to)
        onChanged()
        return true
    }
}

private fun dp(context: Context, value: Int) = JianChromeStyle.dp(context, value)
