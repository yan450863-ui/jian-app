package com.cookiejarapps.android.smartcookieweb.browser.home

import android.content.Context
import android.util.AttributeSet
import android.widget.GridView
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle

class HomeShortcutGrid(context: Context, attrs: AttributeSet) : GridView(context, attrs) {
    private var measuredColumns = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cellWidth = JianChromeStyle.dp(context, 72)
        val gap = JianChromeStyle.dp(context, 6)
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
        val columns = ((maxWidth + gap) / (cellWidth + gap)).coerceIn(1, 5)
            .coerceAtMost(count.coerceAtLeast(1))
        if (columns != measuredColumns) {
            measuredColumns = columns
            numColumns = columns
        }
        val width = (columns * (cellWidth + gap) - gap).coerceAtMost(maxWidth)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }
}
