package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.lib.state.ext.flow

internal class TabletTabStrip(
    private val browser: BrowserActivity,
    private val host: FrameLayout,
    private val contentView: View,
    private val owner: LifecycleOwner,
) {
    private data class Tab(val id: String, val title: String, val icon: Bitmap?, val home: Boolean, val active: Boolean, val task: Boolean)

    private val app = browser.components
    private var observing: Job? = null
    private var fullscreen = false
    private var tabs = emptyList<Tab>()
    private var privateGroup = false
    private fun dp(value: Int) = JianChromeStyle.dp(browser, value)

    private val list by lazy {
        RecyclerView(browser).apply {
            layoutManager = LinearLayoutManager(browser, RecyclerView.HORIZONTAL, false)
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(16))
            itemAnimator = null
            adapter = TabAdapter()
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) post { revealSelection() }
            }
        }
    }
    private val add by lazy {
        JianChromeStyle.icon(browser, R.drawable.jian_chrome_add, browser.getString(R.string.jian_tabs_new_tab)) {
            browser.openJianTab()
        }
    }
    private val bar by lazy {
        LinearLayout(browser).apply {
            setPaddingRelative(dp(6), 0, dp(4), 0)
            addView(list, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(add, dp(48), dp(48))
            addView(JianChromeStyle.icon(browser, R.drawable.jian_chrome_bookmark,
                browser.getString(R.string.jian_browser_bookmarks), click = browser::openJianBookmarks), dp(48), dp(48))
        }
    }

    init { updateWindow() }

    fun setFullscreen(enabled: Boolean) {
        fullscreen = enabled
        updateWindow()
    }

    fun updateWindow() {
        val visible = !fullscreen && host.resources.getBoolean(R.bool.jian_wide_window)
        if (visible == (observing != null)) return
        val height = if (visible) dp(48) else 0
        val params = contentView.layoutParams as FrameLayout.LayoutParams
        params.topMargin = height
        contentView.layoutParams = params
        if (!visible) {
            observing?.cancel()
            observing = null
            host.removeView(bar)
            tabs = emptyList()
            list.adapter?.notifyDataSetChanged()
            return
        }
        host.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.TOP))
        observing = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(app.store.flow(owner), app.ecosystemPageRead.taskTab) { state, task ->
                    val group = state.selectedTab?.content?.private == true
                    group to state.tabs.filter { it.content.private == group }.map { tab ->
                        val content = tab.content
                        val title = when {
                            tab.id == task -> browser.getString(R.string.jian_ecosystem_task_active)
                            content.url == "about:homepage" -> browser.getString(R.string.homepage_title)
                            else -> content.title.ifBlank { content.url }
                        }
                        Tab(tab.id, title, content.icon, content.url == "about:homepage", tab.id == state.selectedTabId, tab.id == task)
                    }
                }.distinctUntilChanged().collect { (group, rows) ->
                    val reveal = tabs.firstOrNull { it.active }?.id != rows.firstOrNull { it.active }?.id ||
                        tabs.indexOfFirst { it.active } != rows.indexOfFirst { it.active } || group != privateGroup
                    privateGroup = group
                    tabs = rows
                    bar.setBackgroundResource(if (group) R.color.jian_browser_private_fill else R.color.jian_browser_address)
                    add.contentDescription = browser.getString(if (group) R.string.jian_tabs_new_private_tab else R.string.jian_tabs_new_tab)
                    add.tooltipText = add.contentDescription
                    list.adapter?.notifyDataSetChanged()
                    if (reveal) revealSelection()
                }
            }
        }
    }

    private fun revealSelection() {
        val index = tabs.indexOfFirst { it.active }
        if (index < 0) return
        val layout = list.layoutManager as LinearLayoutManager
        val item = layout.findViewByPosition(index)
        val inset = dp(16)
        if (item == null || item.left < inset || item.right > list.width - inset) {
            layout.scrollToPositionWithOffset(index, ((list.width - dp(196)) / 2).coerceAtLeast(0))
        }
    }

    private inner class TabAdapter : RecyclerView.Adapter<TabHolder>() {
        override fun getItemCount() = tabs.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TabHolder()
        override fun onBindViewHolder(holder: TabHolder, position: Int) = holder.bind(tabs[position])
    }

    private inner class TabHolder : RecyclerView.ViewHolder(LinearLayout(browser)) {
        private val title = TextView(browser).apply {
            isFocusable = true
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(12), 0, 0, 0)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            compoundDrawablePadding = dp(8)
            textSize = 14f
            background = JianChromeStyle.background(browser)
        }
        private val close = JianChromeStyle.icon(browser, R.drawable.mozac_ic_cross_24,
            browser.getString(R.string.jian_tabs_close), iconSize = 18) {
            val row = tabs.getOrNull(bindingAdapterPosition) ?: return@icon
            val live = app.store.state.findTab(row.id) ?: return@icon
            if (live.content.private == browser.isJianPrivateMode && live.id != app.ecosystemPageRead.taskTab.value) {
                browser.closeWithUndo(live)
            }
        }

        init {
            (itemView as LinearLayout).apply {
                layoutParams = RecyclerView.LayoutParams(dp(196), dp(48))
                addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
                addView(close, dp(48), dp(48))
            }
        }

        fun bind(tab: Tab) {
            val ink = browser.getColor(if (!tab.active) R.color.jian_browser_muted else if (privateGroup)
                R.color.jian_browser_private_ink else R.color.jian_browser_reading_ink)
            itemView.background = if (tab.active) JianChromeStyle.shape(browser, browser.getColor(R.color.jian_browser_surface), 14).apply {
                val radius = dp(14).toFloat()
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            } else null
            itemView.isSelected = tab.active
            title.isSelected = false
            close.isSelected = false
            title.text = tab.title
            title.tooltipText = tab.title
            title.setTextColor(ink)
            title.setTypeface(null, if (tab.active) Typeface.BOLD else Typeface.NORMAL)
            val fallback = when {
                privateGroup -> R.drawable.jian_chrome_private
                tab.home -> R.drawable.ic_home
                else -> R.drawable.mozac_ic_globe_24
            }
            val icon = tab.icon?.let { BitmapDrawable(browser.resources, it) }
                ?: browser.getDrawable(fallback)?.mutate()?.apply { setTint(ink) }
            icon?.setBounds(0, 0, dp(18), dp(18))
            title.setCompoundDrawablesRelative(icon, null, null, null)
            title.setOnClickListener {
                val live = app.store.state.findTab(tab.id) ?: return@setOnClickListener
                if (live.content.private == browser.isJianPrivateMode && live.id != app.store.state.selectedTabId) browser.showJianTab(live.id)
            }
            close.isVisible = !tab.task
            close.contentDescription = browser.getString(R.string.jian_tabs_close_named, tab.title)
        }
    }
}
