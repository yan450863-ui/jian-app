package com.cookiejarapps.android.smartcookieweb.browser.home

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutGridAdapter
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle

class HomeShortcutGrid(context: Context, attrs: AttributeSet) : RecyclerView(context, attrs) {
    private val columnWidth = JianChromeStyle.dp(context, 78)
    private val grid = GridLayoutManager(context, 2).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                (this@HomeShortcutGrid.adapter as? ShortcutGridAdapter)?.spanSize(position) ?: 2
        }
    }

    init {
        layoutManager = grid
        isNestedScrollingEnabled = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        itemAnimator = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            columnWidth * 5
        } else MeasureSpec.getSize(widthMeasureSpec)
        val columns = (maxWidth / columnWidth).coerceIn(1, 7)
        grid.spanCount = columns * 2
        (adapter as? ShortcutGridAdapter)?.setColumns(columns)
        val width = (columns * columnWidth).coerceAtMost(maxWidth)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else heightMeasureSpec
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), height)
    }
}
