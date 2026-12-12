package com.cookiejarapps.android.smartcookieweb.browser.toolbar

import android.graphics.PointF
import android.view.View
import android.view.ViewConfiguration
import com.cookiejarapps.android.smartcookieweb.browser.SwipeGestureListener
import com.cookiejarapps.android.smartcookieweb.ext.getRectWithScreenLocation
import com.cookiejarapps.android.smartcookieweb.ext.isKeyboardVisible
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import mozilla.components.browser.state.store.BrowserStore

internal class ToolbarTabsGestureHandler(
    private val toolbar: View,
    private val store: BrowserStore,
    private val openTabs: () -> Unit,
) : SwipeGestureListener {
    private val preferences = UserPreferences(toolbar.context)
    private val toolbarAtBottom get() = preferences.shouldUseBottomToolbar
    private val configuration = ViewConfiguration.get(toolbar.context)
    private val swipe = ToolbarTabsSwipe(configuration.scaledTouchSlop.toFloat(), 48f * toolbar.resources.displayMetrics.density)
    private var sourceTabId: String? = null
    private var firstUpdate = false

    private fun canOpen() = preferences.swipeToolbarForTabs && toolbar.isShown && toolbar.isAttachedToWindow &&
        toolbar.hasWindowFocus() && !toolbar.rootView.isKeyboardVisible()

    override fun onSwipeStarted(start: PointF, next: PointF): Boolean {
        if (!canOpen()) return false
        val bounds = toolbar.getRectWithScreenLocation()
        if (start.x < bounds.left || start.x >= bounds.right || start.y < bounds.top || start.y >= bounds.bottom) return false
        if (!swipe.start(next.x - start.x, next.y - start.y, toolbarAtBottom)) return false
        sourceTabId = store.state.selectedTabId
        firstUpdate = true
        return true
    }

    override fun onSwipeUpdate(distanceX: Float, distanceY: Float) {
        if (firstUpdate) firstUpdate = false else swipe.move(distanceX, distanceY)
    }

    override fun onSwipeFinished(velocityX: Float, velocityY: Float) {
        val completed = swipe.finish(velocityY, configuration.scaledMinimumFlingVelocity.toFloat())
        val sameTab = sourceTabId == store.state.selectedTabId
        sourceTabId = null
        if (completed && sameTab && canOpen()) openTabs()
    }

    override fun onSwipeCancelled() {
        swipe.cancel()
        sourceTabId = null
        firstUpdate = false
    }
}
