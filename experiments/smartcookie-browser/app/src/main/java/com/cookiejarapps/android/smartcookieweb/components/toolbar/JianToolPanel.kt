// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import mozilla.components.ui.icons.R as Icons

/** White tool surface: fixed <=30% of this dialog's inset-safe window, horizontal pages only. */
internal class JianToolPanel(context: Context, private val onSettings: () -> Unit,
    private val onExit: () -> Unit) : Dialog(context) {
    data class Tool(
        val key: String,
        val label: String,
        val icon: Int,
        val enabled: Boolean = true,
        val selected: Boolean = false,
        val toggle: Boolean = false,
        val longAction: (() -> Unit)? = null,
        val page: Int = 0,
        val action: () -> Unit
    )

    private val root = FrameLayout(context)
    private val sheet = LinearLayout(context)
    private var tools: List<Tool> = emptyList()
    private var pager: RecyclerView? = null
    private var currentPage = 0
    private var pages = 1
    private var pageItems: List<List<Tool>> = emptyList()
    private var indicator: LinearLayout? = null
    private var geometry = ""
    private var rebuildPending = false
    private val rebuild = Runnable {
        rebuildPending = false
        layoutPanel()
    }

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(root)
        root.setOnClickListener { dismiss() }
        sheet.isClickable = true
        sheet.background = JianChromeStyle.shape(context,
            JianChromeStyle.color(context, R.color.jian_browser_surface), 24).apply {
            val radius = dp(24).toFloat()
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        root.addView(sheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        ViewCompat.setAccessibilityPaneTitle(sheet, context.getString(R.string.jian_browser_tools))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scheduleLayout() }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            scheduleLayout()
            WindowInsetsCompat.CONSUMED
        }
        setOnDismissListener {
            root.removeCallbacks(rebuild)
            rebuildPending = false
            pager?.adapter = null
        }
    }

    fun showTools(value: List<Tool>) {
        tools = value
        pageItems = emptyList()
        currentPage = 0
        geometry = ""
        show()
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.32f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            WindowCompat.getInsetsController(this, root).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
        }
        ViewCompat.requestApplyInsets(root)
        scheduleLayout()
    }

    fun updateTools(value: List<Tool>) {
        val changed = tools.map { listOf(it.key, it.label, it.enabled, it.selected, it.icon, it.page) } !=
            value.map { listOf(it.key, it.label, it.enabled, it.selected, it.icon, it.page) }
        tools = value
        if (isShowing && changed) {
            geometry = ""
            scheduleLayout()
        }
    }

    private fun dp(value: Int) = JianChromeStyle.dp(context, value)

    private fun scheduleLayout() {
        if (!rebuildPending && isShowing) {
            rebuildPending = true
            root.post(rebuild)
        }
    }

    private fun layoutPanel() {
        if (!isShowing) return
        val width = root.width - root.paddingLeft - root.paddingRight
        val available = root.height - root.paddingTop - root.paddingBottom
        if (width <= 0 || available <= 0) return
        val cap = floor(available * 0.30).toInt()
        val paint = TextPaint().apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, context.resources.displayMetrics)
        }
        val font = paint.fontMetricsInt
        val twoLines = font.bottom - font.top + ceil(paint.fontSpacing.toDouble()).toInt()
        val normalRow = max(dp(50), dp(22 + 3 + 4) + twoLines)
        val dividerHeight = dp(1).coerceAtLeast(1)
        val footer = dp(48)
        val pagerIndicatorHeight = dp(10)
        val compact = cap < normalRow + footer + pagerIndicatorHeight + dividerHeight + dp(6)
        val padding = dp(if (compact) 0 else 6)
        val rowHeight = if (compact) max(dp(48), twoLines + dp(4)) else normalRow
        val pagerWidth = width - padding * 2
        val longest = tools.maxOfOrNull { paint.measureText(it.label) } ?: 0f
        val minTileWidth = if (compact) max(dp(82), (longest / 2 + dp(32)).roundToInt())
            else max(dp(56), (longest / 2 + dp(12)).roundToInt())
        val columns = (pagerWidth / minTileWidth).coerceIn(1, 4)
        val indicatorHeight = if (compact) 0 else pagerIndicatorHeight
        val rows = if (compact) 1 else ((cap - footer - dividerHeight - indicatorHeight - padding) / rowHeight).coerceIn(1, 2)
        val height = rowHeight * rows + footer + dividerHeight + indicatorHeight + padding
        if (height > cap || pagerWidth < dp(144)) {
            dismiss()
            Toast.makeText(context, R.string.jian_browser_space_needed, Toast.LENGTH_SHORT).show()
            return
        }
        val signature = "$width/$available/$columns/$rows/$rowHeight/$compact"
        if (signature == geometry) return
        geometry = signature
        val firstTool = pageItems.getOrNull(currentPage)?.firstOrNull()?.key
        pageItems = tools.groupBy { it.page }.toSortedMap().values.flatMap { it.chunked(columns * rows) }
        pages = max(1, pageItems.size)
        if (firstTool != null) {
            currentPage = pageItems.indexOfFirst { page -> page.any { it.key == firstTool } }.takeIf { it >= 0 }
                ?: currentPage
        }
        currentPage = currentPage.coerceIn(0, pages - 1)
        sheet.removeAllViews()
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(padding, padding, padding, 0)
        sheet.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.BOTTOM)
        val recycler = RecyclerView(context).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            adapter = Pages(columns, rows, rowHeight, pagerWidth, compact)
        }
        pager?.adapter = null
        pager = recycler
        val snap = PagerSnapHelper().also { it.attachToRecyclerView(recycler) }
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(view: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) {
                    snap.findSnapView(view.layoutManager)?.let {
                        currentPage = view.getChildAdapterPosition(it).coerceAtLeast(0)
                        updatePageLabel()
                    }
                }
            }
        })
        sheet.addView(recycler, LinearLayout.LayoutParams(pagerWidth, rowHeight * rows))
        indicator = if (indicatorHeight > 0) LinearLayout(context).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            sheet.addView(this, LinearLayout.LayoutParams(pagerWidth, indicatorHeight))
        } else null
        sheet.addView(View(context).apply {
            setBackgroundColor(context.getColor(R.color.jian_browser_menu_divider))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dividerHeight).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        val actions = FrameLayout(context)
        val targetWidth = dp(48)
        fun addFooter(slot: Int, label: Int, drawable: Int, size: Int, action: () -> Unit) {
            val columnWidth = pagerWidth / 4
            val narrowColumns = 4 - pagerWidth % 4
            val center = if (columnWidth >= targetWidth) {
                slot * columnWidth + (slot - narrowColumns).coerceAtLeast(0)
            } else {
                pagerWidth / 2 + (slot - 2) * targetWidth
            }
            val button = JianChromeStyle.icon(context, drawable, context.getString(label), iconSize = size) {
                dismiss()
                action()
            }
            actions.addView(button, FrameLayout.LayoutParams(targetWidth, footer, Gravity.START).apply {
                marginStart = center - targetWidth / 2
            })
        }
        addFooter(1, R.string.jian_browser_settings, Icons.drawable.mozac_ic_settings_24, 28, onSettings)
        addFooter(2, R.string.jian_browser_exit, R.drawable.jian_ic_exit, 28, onExit)
        addFooter(3, R.string.jian_browser_close_tools, Icons.drawable.mozac_ic_chevron_down_24, 32) {}
        sheet.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, footer))
        recycler.scrollToPosition(currentPage)
        updatePageLabel()
    }

    private fun updatePageLabel() {
        ViewCompat.setStateDescription(pager ?: return,
            context.getString(R.string.jian_browser_page, currentPage + 1, pages))
        indicator?.apply {
            removeAllViews()
            repeat(pages) { index ->
                addView(View(context).apply {
                    val color = if (index == currentPage) R.color.jian_browser_focus else R.color.jian_browser_menu_divider
                    background = JianChromeStyle.shape(context, context.getColor(color), 2)
                }, LinearLayout.LayoutParams(dp(if (index == currentPage) 14 else 6), dp(2)).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                })
            }
        }
    }

    private inner class Pages(private val columns: Int, private val rows: Int,
        private val rowHeight: Int, private val pageWidthPx: Int, private val compact: Boolean
    ) : RecyclerView.Adapter<Page>() {
        override fun getItemCount() = pages
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Page = Page(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The new View's width is still zero inside apply; use the measured page budget.
            layoutParams = RecyclerView.LayoutParams(this@Pages.pageWidthPx, rowHeight * rows)
        })

        override fun onBindViewHolder(holder: Page, position: Int) {
            holder.content.removeAllViews()
            repeat(rows) { rowIndex ->
                val row = LinearLayout(context)
                repeat(columns) { column ->
                    val tool = pageItems.getOrNull(position)?.getOrNull(rowIndex * columns + column)
                    val button = if (tool == null) View(context) else toolButton(tool, compact)
                    row.addView(button, LinearLayout.LayoutParams(0, rowHeight, 1f))
                }
                holder.content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight))
            }
        }
    }

    private fun toolButton(tool: Tool, compact: Boolean) = Button(context).apply {
        text = tool.label
        textSize = 12f
        isAllCaps = false
        minWidth = dp(48)
        minHeight = dp(48)
        setPadding(dp(4), dp(2), dp(4), dp(2))
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        contentDescription = tool.label
        setTextColor(JianChromeStyle.ink(context))
        background = JianChromeStyle.background(context)
        stateListAnimator = null
        elevation = 0f
        isEnabled = tool.enabled
        isSelected = tool.selected
        letterSpacing = 0f
        val icon = context.getDrawable(tool.icon)?.mutate()?.apply {
            val tint = if (tool.enabled) toolTone(tool.key).ink else R.color.jian_browser_disabled
            setTint(context.getColor(tint))
            setBounds(0, 0, dp(22), dp(22))
        }
        if (compact) setCompoundDrawablesRelative(icon, null, null, null)
        else setCompoundDrawables(null, icon, null, null)
        compoundDrawablePadding = dp(3)
        tooltipText = tool.label
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.isCheckable = tool.toggle
                info.isChecked = tool.selected
            }
        }
        setOnClickListener {
            // Resolve the latest callback, even if state changed while this page was off-screen.
            val current = tools.firstOrNull { it.key == tool.key }
            if (current?.enabled == true) {
                dismiss()
                current.action()
            }
        }
        if (tool.longAction != null) setOnLongClickListener {
            val current = tools.firstOrNull { it.key == tool.key }
            val action = current?.longAction ?: return@setOnLongClickListener false
            if (!current.enabled) return@setOnLongClickListener false
            dismiss()
            action()
            true
        }
    }

    private fun toolTone(key: String) = when (key) {
        "downloads" -> JianChromeStyle.Tone.Download
        "reader", "translate", "find" -> JianChromeStyle.Tone.Reading
        "bookmarks", "save-bookmark", "history", "save-offline", "offline-library", "pdf", "print" -> JianChromeStyle.Tone.Library
        "scripts", "block-ads", "mark-ad" -> JianChromeStyle.Tone.Extension
        "private" -> JianChromeStyle.Tone.Private
        else -> JianChromeStyle.Tone.System
    }

    private class Page(val content: LinearLayout) : RecyclerView.ViewHolder(content)
}
