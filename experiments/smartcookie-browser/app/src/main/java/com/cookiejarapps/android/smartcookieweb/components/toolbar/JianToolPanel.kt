// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextUtils
import android.view.Gravity
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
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
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import kotlin.math.ceil
import kotlin.math.max

/** Inset-safe bottom sheet with a fixed footer. */
internal class JianToolPanel(
    context: Context,
    private val currentTools: () -> List<Tool>,
    private val isPrivate: () -> Boolean,
    private val onSettings: () -> Unit,
    private val onExit: () -> Unit,
) : Dialog(context) {
    data class Tool(
        val key: String,
        val label: String,
        val icon: Int,
        val enabled: Boolean = true,
        val selected: Boolean = false,
        val toggle: Boolean = false,
        val longAction: (() -> Unit)? = null,
        val longActionLabel: Int? = null,
        val page: Int = 0,
        val stateDescription: Int? = null,
        val action: () -> Unit
    )

    private val root = FrameLayout(context)
    private val sheet = LinearLayout(context)
    private var tools: List<Tool> = emptyList()
    private var pager: RecyclerView? = null
    private var pageSnap: PagerSnapHelper? = null
    private var currentPage = 0
    private var pages = 1
    private var pageItems: List<List<Tool>> = emptyList()
    private var indicator: LinearLayout? = null
    private var geometry = ""
    private var rebuildPending = false
    private var animateOpening = false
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
            pageSnap?.attachToRecyclerView(null)
            pageSnap = null
            pager?.adapter = null
            pager = null
        }
    }

    fun showTools(value: List<Tool>) {
        animateOpening = android.animation.ValueAnimator.areAnimatorsEnabled()
        tools = value
        pageItems = emptyList()
        currentPage = 0
        geometry = ""
        sheet.removeAllViews()
        window?.apply {
            if (isPrivate()) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        show()
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (context.resources.getBoolean(R.bool.jian_wide_window)) 0.18f else 0.32f)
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
        val previous = tools
        tools = value
        if (!isShowing) return
        if (isPrivate()) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val layoutChanged = previous.size != value.size || value.indices.any { index ->
            val before = previous[index]
            val after = value[index]
            before.key != after.key || before.label != after.label || before.page != after.page ||
                before.toggle != after.toggle || before.longActionLabel != after.longActionLabel ||
                (before.longAction == null) != (after.longAction == null)
        }
        if (layoutChanged) {
            geometry = ""
            scheduleLayout()
            return
        }
        if (geometry.isEmpty()) return
        val adapter = pager?.adapter ?: return
        val changedKeys = value.indices.mapNotNull { index ->
            val before = previous[index]
            val after = value[index]
            after.key.takeIf { before.enabled != after.enabled || before.selected != after.selected ||
                before.icon != after.icon || before.stateDescription != after.stateDescription }
        }.toSet()
        if (changedKeys.isEmpty()) return
        val change = ToolStateChange(changedKeys)
        pageItems.forEachIndexed { index, page ->
            if (page.any { it.key in changedKeys }) adapter.notifyItemChanged(index, change)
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
        val wide = context.resources.getBoolean(R.bool.jian_wide_window)
        val usableWidth = root.width - root.paddingLeft - root.paddingRight
        val width = if (wide) minOf(usableWidth - dp(16), dp(408)) else usableWidth
        val edgeMargin = if (wide) dp(8) else 0
        val available = root.height - root.paddingTop - root.paddingBottom - 2 * edgeMargin
        if (width <= 0 || available <= 0) return
        val signature = "$wide/$width/$available/${context.resources.configuration.fontScale}/${root.layoutDirection}"
        if (signature == geometry) return
        val preferredCap = (available * 0.55).toInt()
        val paint = menuButton().paint
        val font = paint.fontMetricsInt
        val twoLines = font.bottom - font.top + ceil(paint.fontSpacing.toDouble()).toInt()
        val normalRow = max(dp(76), dp(JianChromeStyle.badgeSize(false)) + dp(4) + 2 * dp(1) + twoLines)
        val dividerHeight = dp(1).coerceAtLeast(1)
        val pagerIndicatorHeight = dp(12)
        val touchSize = dp(48)
        val standardFooter = dp(56)
        val standardPadding = dp(10)
        val standardFixedHeight = standardFooter + standardPadding + pagerIndicatorHeight + dividerHeight
        val needsCompact = preferredCap < normalRow + standardFixedHeight
        val compactRow = max(touchSize, twoLines + dp(4))
        val compactRows = compactMenuRows(compactRow, touchSize + dividerHeight, preferredCap)
        val maxRows = if (width > available) 2 else 3
        val minimumPanelWidth = touchSize * 3
        val labels = tools.map { it.label }
        val textDirection = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            TextDirectionHeuristics.FIRSTSTRONG_RTL
        } else TextDirectionHeuristics.FIRSTSTRONG_LTR
        fun columnsThatFit(pagerWidth: Int, compact: Boolean): Int {
            val minimumTileWidth = dp(if (compact) 90 else 64)
            val contentInsets = 2 * dp(4) + if (compact) dp(JianChromeStyle.badgeSize(true)) + dp(6) else 0
            return (4 downTo 2).firstOrNull { columns ->
                val tileWidth = pagerWidth / columns
                fun fits(label: String, labelWidth: Int): Boolean {
                    if (labelWidth <= 0) return false
                    val layout = StaticLayout.Builder.obtain(label, 0, label.length, paint, labelWidth)
                        .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                        .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                        .setTextDirection(textDirection)
                        .setMaxLines(2)
                        .build()
                    return layout.lineCount in 1..2 && layout.getLineEnd(layout.lineCount - 1) == label.length &&
                        (0 until layout.lineCount).all { line -> layout.getLineMax(line) <= labelWidth }
                }
                tileWidth >= minimumTileWidth && labels.all { fits(it, tileWidth - contentInsets) }
            } ?: 1
        }
        val canGainRow = maxRows == 2 && compactRows == 2 && preferredCap < 2 * normalRow + standardFixedHeight
        val compactColumns = if (needsCompact || canGainRow) columnsThatFit(width, compact = true) else 0
        val compact = needsCompact || compactColumns >= 2
        val footer = if (compact) touchSize else standardFooter
        val paddingTop = if (compact) 0 else standardPadding
        val sidePadding = minOf(paddingTop, ((width - minimumPanelWidth) / 2).coerceAtLeast(0))
        val pagerWidth = width - sidePadding * 2
        val columns = when {
            pagerWidth < touchSize * 5 -> 1
            compact -> compactColumns
            else -> columnsThatFit(pagerWidth, compact = false)
        }
        val verticalList = columns == 1
        val compactTiles = compact || verticalList
        val rowHeight = if (compactTiles) compactRow else normalRow
        val wideRows = if (wide && !verticalList) wideMenuRows(
            tools.size, columns, rowHeight, footer + dividerHeight + paddingTop, available,
        ) else null
        val indicatorHeight = if (compact || verticalList || wideRows != null) 0 else pagerIndicatorHeight
        val fixedHeight = footer + dividerHeight + indicatorHeight + paddingTop
        val threeRowHeight = rowHeight * 3 + fixedHeight
        val portraitGridFits = !compact && maxRows == 3 && threeRowHeight <= (available * 0.65).toInt() &&
            columns >= 3
        val rowBudget = if (portraitGridFits) max(preferredCap, threeRowHeight) else preferredCap
        val toolGroups = tools.groupBy { it.page }.toSortedMap().values
        val contentRows = (toolGroups.maxOfOrNull { (it.size + columns - 1) / columns } ?: 1).coerceAtLeast(1)
        val rows = when {
            verticalList -> 1
            wideRows != null -> wideRows
            compact -> minOf(compactRows, contentRows)
            else -> ((rowBudget - fixedHeight) / rowHeight).coerceIn(1, minOf(maxRows, contentRows))
        }
        val toolAreaHeight = if (verticalList) singleColumnMenuHeight(
            rowHeight, tools.size, rowBudget - fixedHeight, available - fixedHeight,
        ) else rowHeight * rows
        val height = toolAreaHeight + fixedHeight
        if (height > available || toolAreaHeight < rowHeight || pagerWidth < minimumPanelWidth) {
            dismiss()
            Toast.makeText(context, R.string.jian_browser_space_needed, Toast.LENGTH_SHORT).show()
            return
        }
        val slots = columns * rows
        geometry = signature
        val oldPager = pager
        val previousListPosition = (oldPager?.layoutManager as? LinearLayoutManager)
            ?.takeIf { it.orientation == RecyclerView.VERTICAL }
            ?.findFirstVisibleItemPosition()?.takeIf { it != RecyclerView.NO_POSITION }
        val previousPage = previousListPosition ?: currentPage
        val previousKeys = pageItems.getOrNull(previousPage).orEmpty().map { it.key }
        val focused = sheet.findFocus()?.takeUnless { it.isInTouchMode }
        val focusedPage = focused?.let { oldPager?.findContainingViewHolder(it) as? Page }
        val focusedKey = focusedPage?.buttons?.entries?.firstOrNull { it.value === focused }?.key
        val focusedFooter = focused?.tag as? Int
        val preferredKey = focusedKey?.takeIf { key ->
            tools.any { it.key == key && it.enabled }
        }
        // Keep normal phone pages. A tight grid must not strand a tool on its own page.
        pageItems = if (wideRows != null || toolGroups.any { it.size > slots }) {
            tools.chunked(slots)
        } else toolGroups.toList()
        pages = max(1, pageItems.size)
        fun pageFor(key: String): Int? = pageItems.indexOfFirst { page -> page.any { it.key == key } }.takeIf { it >= 0 }
        currentPage = (preferredKey?.let(::pageFor) ?: previousKeys.firstNotNullOfOrNull(::pageFor) ?: previousPage)
            .coerceIn(0, pages - 1)
        sheet.removeAllViews()
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(sidePadding, paddingTop, sidePadding, 0)
        if (wide) {
            val edge = if (UserPreferences(context).shouldUseBottomToolbar) Gravity.BOTTOM else Gravity.TOP
            sheet.background = JianChromeStyle.shape(context, context.getColor(R.color.jian_browser_surface), 20)
            sheet.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.END or edge).apply {
                marginEnd = edgeMargin
                topMargin = edgeMargin
                bottomMargin = edgeMargin
            }
        } else {
            sheet.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.BOTTOM)
        }
        if (animateOpening && wide) {
            val bottom = UserPreferences(context).shouldUseBottomToolbar
            sheet.pivotX = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0f else width.toFloat()
            sheet.pivotY = if (bottom) height.toFloat() else 0f
            sheet.scaleX = 0.94f
            sheet.scaleY = 0.94f
            sheet.alpha = 0.5f
            sheet.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170L)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        animateOpening = false
        val recycler = RecyclerView(context).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(context, if (verticalList) RecyclerView.VERTICAL else RecyclerView.HORIZONTAL, false)
            isVerticalScrollBarEnabled = verticalList
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            adapter = Pages(columns, rows, rowHeight, pagerWidth, compactTiles, verticalList)
        }
        pageSnap?.attachToRecyclerView(null)
        pager?.adapter = null
        pager = recycler
        pageSnap = if (verticalList) null else PagerSnapHelper().also { it.attachToRecyclerView(recycler) }
        if (!verticalList) recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(view: RecyclerView, state: Int) {
                if (view !== pager) return
                if (state == RecyclerView.SCROLL_STATE_IDLE) settlePage(view)
            }
        })
        sheet.addView(recycler, LinearLayout.LayoutParams(pagerWidth, toolAreaHeight))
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
        val targetWidth = (pagerWidth / 5).coerceIn(touchSize, dp(72))
        fun addFooter(edge: Int, label: Int, drawable: Int, action: () -> Unit) {
            val button = JianChromeStyle.icon(context, drawable, context.getString(label), iconSize = 26) {
                dismiss()
                action()
            }
            button.tag = label
            actions.addView(button, FrameLayout.LayoutParams(targetWidth, footer, edge))
        }
        addFooter(Gravity.START, R.string.jian_browser_exit, R.drawable.jian_chrome_exit, onExit)
        addFooter(Gravity.END, R.string.jian_browser_settings, R.drawable.jian_chrome_settings, onSettings)
        sheet.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, footer))
        val restoredPage = currentPage
        (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(restoredPage, 0)
        if (focusedKey != null || focusedFooter != null) recycler.doOnNextLayout {
            if (!isShowing || pager !== recycler || currentPage != restoredPage ||
                recycler.isInTouchMode || recycler.scrollState != RecyclerView.SCROLL_STATE_IDLE
            ) {
                return@doOnNextLayout
            }
            val page = recycler.findViewHolderForAdapterPosition(restoredPage) as? Page
            val target = when {
                focusedFooter != null -> actions.findViewWithTag<View>(focusedFooter)
                else -> focusedKey?.let { page?.buttons?.get(it) }?.takeIf { it.isEnabled }
            }
            val fallback = pageItems.getOrNull(restoredPage)?.firstNotNullOfOrNull { tool ->
                page?.buttons?.get(tool.key)?.takeIf { it.isEnabled }
            }
            (target ?: fallback ?: actions.findViewWithTag<View>(R.string.jian_browser_settings))?.requestFocus()
        }
        if (!verticalList) updatePageLabel()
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

    private fun settlePage(recycler: RecyclerView) {
        if (!isShowing || recycler !== pager || recycler.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        val layout = recycler.layoutManager ?: return
        val snap = pageSnap ?: return
        val view = snap.findSnapView(layout) ?: return
        if (snap.calculateDistanceToFinalSnap(layout, view)?.any { it != 0 } == true) return
        val position = recycler.getChildAdapterPosition(view)
        if (position !in pageItems.indices) return
        currentPage = position
        updatePageLabel()
    }

    private inner class Pages(private val columns: Int, private val rows: Int,
        private val rowHeight: Int, private val pageWidthPx: Int, private val compact: Boolean,
        private val verticalList: Boolean,
    ) : RecyclerView.Adapter<Page>() {
        override fun getItemCount() = pages
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Page = Page(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The new View's width is still zero inside apply; use the measured page budget.
            layoutParams = RecyclerView.LayoutParams(this@Pages.pageWidthPx, rowHeight * rows)
        })

        override fun onBindViewHolder(holder: Page, position: Int) {
            holder.content.removeAllViews()
            holder.buttons.clear()
            repeat(rows) { rowIndex ->
                val row = LinearLayout(context)
                repeat(columns) { column ->
                    val slot = rowIndex * columns + column
                    val key = pageItems.getOrNull(position)?.getOrNull(slot)?.key
                    val tool = tools.firstOrNull { it.key == key }
                    val button = when {
                        tool != null -> toolButton(tool, compact).also {
                            if (verticalList) it.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                            holder.buttons[tool.key] = it
                        }
                        else -> View(context)
                    }
                    row.addView(button, LinearLayout.LayoutParams(0, rowHeight, 1f))
                }
                holder.content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight))
            }
        }

        override fun onBindViewHolder(holder: Page, position: Int, payloads: List<Any>) {
            if (payloads.isEmpty() || payloads.any { it !is ToolStateChange }) {
                onBindViewHolder(holder, position)
                return
            }
            val keys = payloads.filterIsInstance<ToolStateChange>().flatMapTo(mutableSetOf()) { it.keys }
            tools.forEach { tool ->
                if (tool.key in keys) holder.buttons[tool.key]?.let { updateToolButton(it, tool, compact) }
            }
        }
    }

    private fun currentTool(shown: Tool): Tool? {
        val liveTools = currentTools()
        val current = liveTools.firstOrNull { it.key == shown.key }
        if (current?.enabled == true && current.label == shown.label && current.longActionLabel == shown.longActionLabel &&
            (shown.longAction == null) == (current.longAction == null)) return current

        updateTools(liveTools)
        Toast.makeText(context, R.string.jian_toolbox_action_changed, Toast.LENGTH_SHORT).show()
        return null
    }

    private fun menuButton() = Button(context).apply {
        textSize = 13f
        isAllCaps = false
        letterSpacing = 0f
        breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
    }

    private fun toolButton(tool: Tool, compact: Boolean) = menuButton().apply {
        text = tool.label
        minWidth = dp(48)
        minHeight = dp(48)
        val verticalPadding = dp(if (compact) 2 else 1)
        setPadding(dp(4), verticalPadding, dp(4), verticalPadding)
        gravity = if (compact) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        contentDescription = tool.label
        setTextColor(JianChromeStyle.ink(context))
        background = JianChromeStyle.background(context)
        stateListAnimator = null
        elevation = 0f
        compoundDrawablePadding = dp(if (compact) 6 else 4)
        tooltipText = tool.label
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.isCheckable = tool.toggle
                info.isChecked = tool.toggle && host.isActivated
                if (host.isEnabled && host.isLongClickable && tool.longActionLabel != null) {
                    val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK
                    info.removeAction(action)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(action.id, context.getString(tool.longActionLabel)))
                }
            }
        }
        setOnClickListener {
            val current = currentTool(tool) ?: return@setOnClickListener
            dismiss()
            current.action()
        }
        if (tool.longAction != null) setOnLongClickListener {
            val action = currentTool(tool)?.longAction ?: return@setOnLongClickListener true
            dismiss()
            action()
            true
        }
        updateToolButton(this, tool, compact)
    }

    private fun updateToolButton(button: Button, tool: Tool, compact: Boolean) {
        button.isEnabled = tool.enabled
        button.isLongClickable = tool.enabled && tool.longAction != null
        button.isActivated = tool.selected
        if (tool.enabled && tool.selected) button.setTextColor(context.getColor(R.color.jian_browser_reading_ink))
        else button.setTextColor(JianChromeStyle.ink(context))
        ViewCompat.setStateDescription(button, tool.stateDescription?.let(context::getString))
        val tone = if (tool.selected) JianChromeStyle.Tone.Reading else JianChromeStyle.Tone.System
        val icon = JianChromeStyle.badge(context, tool.icon, tone, tool.enabled, compact,
            iconSize = 23)
        if (compact) button.setCompoundDrawablesRelative(icon, null, null, null)
        else button.setCompoundDrawables(null, icon, null, null)
    }

    private fun toolTone(key: String) = when (key) {
        "downloads" -> JianChromeStyle.Tone.Download
        "reader", "translate", "find", "spaces" -> JianChromeStyle.Tone.Reading
        "bookmarks", "save-bookmark", "history", "save-offline", "offline-library", "pdf", "print" -> JianChromeStyle.Tone.Library
        "scripts", "block-ads" -> JianChromeStyle.Tone.Extension
        "private" -> JianChromeStyle.Tone.Private
        else -> JianChromeStyle.Tone.System
    }

    private data class ToolStateChange(val keys: Set<String>)

    private class Page(val content: LinearLayout) : RecyclerView.ViewHolder(content) {
        val buttons = mutableMapOf<String, Button>()
    }
}

internal fun singleColumnMenuHeight(rowHeight: Int, toolCount: Int, preferredHeight: Int, availableHeight: Int): Int =
    minOf(rowHeight * toolCount.coerceAtLeast(1), preferredHeight.coerceAtLeast(rowHeight), availableHeight.coerceAtLeast(0))

internal fun compactMenuRows(rowHeight: Int, fixedHeight: Int, preferredHeight: Int): Int =
    if (preferredHeight - fixedHeight >= 2 * rowHeight) 2 else 1

/** The side panel may use the full safe height when that eliminates paging. */
internal fun wideMenuRows(count: Int, columns: Int, rowHeight: Int, fixedHeight: Int, available: Int): Int? =
    ((count + columns - 1) / columns).takeIf { it > 0 && it * rowHeight + fixedHeight <= available }
