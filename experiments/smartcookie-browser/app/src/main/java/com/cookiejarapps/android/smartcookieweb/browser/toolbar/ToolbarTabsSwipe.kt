package com.cookiejarapps.android.smartcookieweb.browser.toolbar

import kotlin.math.abs

internal class ToolbarTabsSwipe(private val touchSlop: Float, private val minimumDistance: Float) {
    private var direction = 0f
    private var horizontal = 0f
    private var vertical = 0f

    fun start(horizontal: Float, vertical: Float, toolbarAtBottom: Boolean): Boolean {
        cancel()
        val inward = if (toolbarAtBottom) -1f else 1f
        if (!horizontal.isFinite() || !vertical.isFinite() ||
            vertical * inward <= touchSlop || abs(vertical) <= abs(horizontal) * 1.5f
        ) return false
        direction = inward
        this.horizontal = horizontal
        this.vertical = vertical
        return true
    }

    fun move(distanceX: Float, distanceY: Float) {
        horizontal -= distanceX
        vertical -= distanceY
    }

    fun finish(velocityY: Float, minimumFlingVelocity: Float): Boolean {
        val complete = direction != 0f && horizontal.isFinite() && vertical.isFinite() && velocityY.isFinite() &&
            vertical * direction >= minimumDistance && abs(vertical) > abs(horizontal) * 1.5f &&
            velocityY * direction > -minimumFlingVelocity
        cancel()
        return complete
    }

    fun cancel() {
        direction = 0f
        horizontal = 0f
        vertical = 0f
    }
}
