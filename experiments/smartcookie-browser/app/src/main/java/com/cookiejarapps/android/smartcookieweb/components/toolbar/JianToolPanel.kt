// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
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

/** Inset-safe bottom sheet with horizontal pages and a fixed footer. */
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
    private var requestedPage: Int? = null
    private var jumpingToPage = false
    private var turnFocusSource: View? = null
    private var pages = 1
    private var pageItems: List<List<Tool>> = emptyList()
    private var indicator: LinearLayout? = null
    private var pageArrow: ImageButton? = null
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
            requestedPage = null
            jumpingToPage = false
            turnFocusSource = null
            pageSnap?.attachToRecyclerView(null)
            pageSnap = null
            pager?.adapter = null
            pager = null
        }
    }

    fun showTools(value: List<Tool>) {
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
        val width = root.width - root.paddingLeft - root.paddingRight
        val available = root.height - root.paddingTop - root.paddingBottom
        if (width <= 0 || available <= 0) return
        val signature = "$width/$available/${context.resources.configuration.fontScale}/${root.layoutDirection}"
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
        val compact = preferredCap < normalRow + standardFooter + standardPadding + pagerIndicatorHeight + dividerHeight
        val footer = if (compact) touchSize else standardFooter
        val paddingTop = if (compact) 0 else standardPadding
        val minimumPanelWidth = touchSize * 3
        val sidePadding = minOf(paddingTop, ((width - minimumPanelWidth) / 2).coerceAtLeast(0))
        val rowHeight = if (compact) max(touchSize, twoLines + dp(4)) else normalRow
        val pagerWidth = width - sidePadding * 2
        val minimumTileWidth = dp(if (compact) 90 else 72)
        val contentInsets = 2 * dp(4) + if (compact) dp(JianChromeStyle.badgeSize(true)) + dp(6) else 0
        val labels = tools.map { it.label }
        val standardTurnLabels = listOf(R.string.jian_browser_more_tools, R.string.jian_browser_common_tools)
        val narrowTurnLabels = listOf(R.string.jian_browser_next_page, R.string.jian_browser_first_page)
        val textDirection = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            TextDirectionHeuristics.FIRSTSTRONG_RTL
        } else TextDirectionHeuristics.FIRSTSTRONG_LTR
        fun columnsThatFit(gridWidth: Int, turnLabels: List<Int> = emptyList()): Int {
            val visibleLabels = labels + turnLabels.map(context::getString)
            return (3 downTo 2).firstOrNull { columns ->
                val tileWidth = gridWidth / columns
                val labelWidth = tileWidth - contentInsets
                tileWidth >= minimumTileWidth && labelWidth > 0 && visibleLabels.all { label ->
                    val layout = StaticLayout.Builder.obtain(label, 0, label.length, paint, labelWidth)
                        .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                        .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                        .setTextDirection(textDirection)
                        .setMaxLines(2)
                        .build()
                    layout.lineCount in 1..2 && layout.getLineEnd(layout.lineCount - 1) == label.length &&
                        (0 until layout.lineCount).all { line -> layout.getLineMax(line) <= labelWidth }
                }
            } ?: 1
        }
        val indicatorHeight = if (compact) 0 else pagerIndicatorHeight
        val maxRows = if (width > available) 2 else 3
        val fixedHeight = footer + dividerHeight + indicatorHeight + paddingTop
        val threeRowHeight = rowHeight * 3 + fixedHeight
        val portraitGridFits = !compact && maxRows == 3 && threeRowHeight <= (available * 0.65).toInt() &&
            columnsThatFit(pagerWidth, standardTurnLabels) == 3
        val rowBudget = if (portraitGridFits) max(preferredCap, threeRowHeight) else preferredCap
        val rows = if (compact) 1 else ((rowBudget - fixedHeight) / rowHeight).coerceIn(1, maxRows)
        val height = rowHeight * rows + fixedHeight
        if (height > available || pagerWidth < minimumPanelWidth) {
            dismiss()
            Toast.makeText(context, R.string.jian_browser_space_needed, Toast.LENGTH_SHORT).show()
            return
        }
        val groupedPaging = rows == 3 && portraitGridFits
        val sideArrowColumns = if (groupedPaging) 3 else columnsThatFit(pagerWidth - touchSize)
        val tilePaging = groupedPaging ||
            (!compact && rows >= 2 && sideArrowColumns < 3 && columnsThatFit(pagerWidth, narrowTurnLabels) == 3)
        val arrowWidth = if (tilePaging) 0 else touchSize
        val gridWidth = pagerWidth - arrowWidth
        val columns = if (tilePaging) 3 else sideArrowColumns
        geometry = signature
        val previousPage = requestedPage ?: currentPage
        val previousKeys = pageItems.getOrNull(previousPage).orEmpty().map { it.key }
        val oldPager = pager
        val focused = sheet.findFocus()?.takeUnless { it.isInTouchMode }
        val focusedPage = focused?.let { oldPager?.findContainingViewHolder(it) as? Page }
        val focusedKey = focusedPage?.buttons?.entries?.firstOrNull { it.value === focused }?.key
        val focusTurn = (focused != null && (focused === pageArrow || focused === focusedPage?.turn)) ||
            (turnFocusSource != null && (focused == null || focused === oldPager))
        val focusedFooter = focused?.tag as? Int
        val preferredKey = focusedKey?.takeIf { key ->
            requestedPage == null && tools.any { it.key == key && it.enabled }
        }
        requestedPage = null
        jumpingToPage = false
        turnFocusSource = null
        val toolsPerPage = columns * rows - if (tilePaging) 1 else 0
        val toolGroups = tools.groupBy { it.page }.toSortedMap().values
        pageItems = if (groupedPaging) {
            toolGroups.flatMap { it.chunked(toolsPerPage) }
        } else {
            toolGroups.flatten().chunked(toolsPerPage)
        }
        pages = max(1, pageItems.size)
        fun pageFor(key: String): Int? = pageItems.indexOfFirst { page -> page.any { it.key == key } }.takeIf { it >= 0 }
        currentPage = (preferredKey?.let(::pageFor) ?: previousKeys.firstNotNullOfOrNull(::pageFor) ?: previousPage)
            .coerceIn(0, pages - 1)
        sheet.removeAllViews()
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(sidePadding, paddingTop, sidePadding, 0)
        sheet.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.BOTTOM)
        val recycler = RecyclerView(context).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            adapter = Pages(columns, rows, rowHeight, gridWidth, compact, tilePaging, groupedPaging)
        }
        pageSnap?.attachToRecyclerView(null)
        pager?.adapter = null
        pager = recycler
        pageSnap = object : PagerSnapHelper() {
            override fun findSnapView(layoutManager: RecyclerView.LayoutManager?): View? =
                if (jumpingToPage) null else super.findSnapView(layoutManager)
        }.also { it.attachToRecyclerView(recycler) }
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(view: RecyclerView, state: Int) {
                if (view !== pager) return
                when (state) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        requestedPage = null
                        jumpingToPage = false
                        turnFocusSource = null
                        updatePageArrow()
                    }
                    RecyclerView.SCROLL_STATE_IDLE -> settlePage(view)
                }
            }
        })
        val gridRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        gridRow.addView(recycler, LinearLayout.LayoutParams(gridWidth, rowHeight * rows))
        pageArrow = if (arrowWidth > 0 && pages > 1) {
            JianChromeStyle.icon(context, R.drawable.jian_chrome_forward, context.getString(R.string.jian_browser_next_page)) {
                val next = ((requestedPage ?: currentPage) + 1) % pages
                showPage(next)
            }.also { gridRow.addView(it, LinearLayout.LayoutParams(arrowWidth, touchSize)) }
        } else null
        sheet.addView(gridRow, LinearLayout.LayoutParams(pagerWidth, rowHeight * rows))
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
        val targetWidth = (pagerWidth / 4).coerceIn(touchSize, dp(72))
        fun addFooter(slot: Int, label: Int, drawable: Int, size: Int, action: () -> Unit) {
            val center = (2 * slot + 1) * pagerWidth / 6
            val button = JianChromeStyle.icon(context, drawable, context.getString(label), iconSize = size) {
                dismiss()
                action()
            }
            button.tag = label
            actions.addView(button, FrameLayout.LayoutParams(targetWidth, footer, Gravity.START).apply {
                marginStart = center - targetWidth / 2
            })
        }
        addFooter(0, R.string.jian_browser_settings, R.drawable.jian_chrome_settings, 28, onSettings)
        addFooter(1, R.string.jian_browser_exit, R.drawable.jian_chrome_exit, 28, onExit)
        addFooter(2, R.string.jian_browser_close_tools, R.drawable.jian_chrome_down, 28) {}
        sheet.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, footer))
        val restoredPage = currentPage
        (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(restoredPage, 0)
        if (focusedKey != null || focusTurn || focusedFooter != null) recycler.doOnNextLayout {
            if (!isShowing || pager !== recycler || requestedPage != null || currentPage != restoredPage ||
                recycler.isInTouchMode || recycler.scrollState != RecyclerView.SCROLL_STATE_IDLE
            ) {
                return@doOnNextLayout
            }
            val page = recycler.findViewHolderForAdapterPosition(restoredPage) as? Page
            val target = when {
                focusedFooter != null -> actions.findViewWithTag<View>(focusedFooter)
                focusTurn -> page?.turn ?: pageArrow
                else -> focusedKey?.let { page?.buttons?.get(it) }?.takeIf { it.isEnabled }
            }
            val fallback = pageItems.getOrNull(restoredPage)?.firstNotNullOfOrNull { tool ->
                page?.buttons?.get(tool.key)?.takeIf { it.isEnabled }
            }
            (target ?: fallback ?: actions.findViewWithTag<View>(R.string.jian_browser_settings))?.requestFocus()
        }
        updatePageLabel()
    }

    private fun updatePageLabel() {
        ViewCompat.setStateDescription(pager ?: return,
            context.getString(R.string.jian_browser_page, currentPage + 1, pages))
        updatePageArrow()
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

    private fun updatePageArrow() {
        pageArrow?.apply {
            val last = (requestedPage ?: currentPage) == pages - 1
            setImageResource(if (last) R.drawable.jian_chrome_back else R.drawable.jian_chrome_forward)
            val label = context.getString(if (last) R.string.jian_browser_first_page else R.string.jian_browser_next_page)
            contentDescription = label
            tooltipText = label
        }
    }

    private fun showPage(target: Int, focusSource: View? = null) {
        val recycler = pager ?: return
        if (!isShowing || target !in pageItems.indices || target == (requestedPage ?: currentPage)) return
        val animate = requestedPage == null && recycler.scrollState == RecyclerView.SCROLL_STATE_IDLE &&
            kotlin.math.abs(currentPage - target) == 1 && ValueAnimator.areAnimatorsEnabled()
        requestedPage = target
        turnFocusSource = focusSource?.takeIf { it.isFocused }
        updatePageArrow()
        if (animate) {
            recycler.smoothScrollToPosition(target)
        } else {
            jumpingToPage = true
            recycler.stopScroll()
            (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(target, 0)
            recycler.doOnNextLayout {
                if (recycler === pager && requestedPage == target) {
                    jumpingToPage = false
                    settlePage(recycler)
                }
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
        val source = turnFocusSource
        val focused = sheet.findFocus()
        val restoreFocus = source != null && (focused == null || focused === source || focused === recycler)
        currentPage = position
        requestedPage = null
        turnFocusSource = null
        updatePageLabel()
        if (restoreFocus) (recycler.findViewHolderForAdapterPosition(position) as? Page)?.turn?.requestFocus()
    }

    private inner class Pages(private val columns: Int, private val rows: Int,
        private val rowHeight: Int, private val pageWidthPx: Int, private val compact: Boolean,
        private val tilePaging: Boolean, private val groupedPaging: Boolean,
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
            holder.turn = null
            repeat(rows) { rowIndex ->
                val row = LinearLayout(context)
                repeat(columns) { column ->
                    val slot = rowIndex * columns + column
                    val key = pageItems.getOrNull(position)?.getOrNull(slot)?.key
                    val tool = tools.firstOrNull { it.key == key }
                    val button = when {
                        tilePaging && pages > 1 && slot == columns * rows - 1 -> {
                            val last = position == pages - 1
                            val label = when {
                                groupedPaging && last -> R.string.jian_browser_common_tools
                                groupedPaging -> R.string.jian_browser_more_tools
                                last -> R.string.jian_browser_first_page
                                else -> R.string.jian_browser_next_page
                            }
                            val icon = if (last) R.drawable.jian_chrome_back else R.drawable.jian_chrome_forward
                            val turn = Tool("page-turn", context.getString(label), icon) {
                                showPage((position + 1) % pages, holder.turn)
                            }
                            toolButton(turn, compact, turn.action).also { holder.turn = it }
                        }
                        tool != null -> toolButton(tool, compact).also { holder.buttons[tool.key] = it }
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

    private fun toolButton(tool: Tool, compact: Boolean, onClick: (() -> Unit)? = null) = menuButton().apply {
        text = tool.label
        minWidth = dp(48)
        minHeight = dp(48)
        val verticalPadding = dp(if (compact) 2 else 1)
        setPadding(dp(4), verticalPadding, dp(4), verticalPadding)
        gravity = Gravity.CENTER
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
                info.isChecked = tool.toggle && host.isSelected
                if (host.isEnabled && host.isLongClickable && tool.longActionLabel != null) {
                    val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK
                    info.removeAction(action)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(action.id, context.getString(tool.longActionLabel)))
                }
            }
        }
        setOnClickListener {
            if (onClick != null) {
                onClick()
            } else {
                val current = currentTool(tool) ?: return@setOnClickListener
                dismiss()
                current.action()
            }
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
        button.isSelected = tool.selected
        ViewCompat.setStateDescription(button, tool.stateDescription?.let(context::getString))
        val icon = JianChromeStyle.badge(context, tool.icon, toolTone(tool.key), tool.enabled, compact,
            iconSize = if (compact) 24 else 28, selected = tool.selected)
        if (compact) button.setCompoundDrawablesRelative(icon, null, null, null)
        else button.setCompoundDrawables(null, icon, null, null)
    }

    private fun toolTone(key: String) = when (key) {
        "downloads" -> JianChromeStyle.Tone.Download
        "reader", "translate", "find", "page-turn" -> JianChromeStyle.Tone.Reading
        "bookmarks", "save-bookmark", "history", "save-offline", "offline-library", "pdf", "print" -> JianChromeStyle.Tone.Library
        "scripts", "block-ads" -> JianChromeStyle.Tone.Extension
        "private" -> JianChromeStyle.Tone.Private
        else -> JianChromeStyle.Tone.System
    }

    private data class ToolStateChange(val keys: Set<String>)

    private class Page(val content: LinearLayout) : RecyclerView.ViewHolder(content) {
        val buttons = mutableMapOf<String, Button>()
        var turn: Button? = null
    }
}
