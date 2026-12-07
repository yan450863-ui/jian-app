package com.cookiejarapps.android.smartcookieweb.browser.toolbar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarTabsSwipeTest {
    private val swipe = ToolbarTabsSwipe(touchSlop = 8f, minimumDistance = 48f)

    @Test fun bottomToolbarRequiresAnUpwardSwipeAndTopToolbarRequiresDownward() {
        assertTrue(swipe.start(1f, -12f, toolbarAtBottom = true))
        swipe.move(0f, 40f)
        assertTrue(swipe.finish(-100f, 50f))
        assertFalse(swipe.start(1f, -12f, toolbarAtBottom = false))
        assertTrue(swipe.start(1f, 12f, toolbarAtBottom = false))
        swipe.move(0f, -40f)
        assertTrue(swipe.finish(100f, 50f))
        assertFalse(swipe.start(1f, 12f, toolbarAtBottom = true))
    }

    @Test fun shortSwipesAndHorizontalMovementDoNotOpenTabsEvenWhenFast() {
        assertFalse(swipe.start(15f, -12f, toolbarAtBottom = true))
        assertFalse(swipe.start(0f, -7f, toolbarAtBottom = true))
        assertTrue(swipe.start(0f, -12f, toolbarAtBottom = true))
        assertFalse(swipe.finish(-2000f, 50f))
        assertTrue(swipe.start(0f, -12f, toolbarAtBottom = true))
        swipe.move(-60f, 40f)
        assertFalse(swipe.finish(0f, 50f))
    }

    @Test fun returningToTheToolbarOrFlingingBackCancelsOpening() {
        assertTrue(swipe.start(0f, -12f, toolbarAtBottom = true))
        swipe.move(0f, 60f)
        swipe.move(0f, -50f)
        assertFalse(swipe.finish(0f, 50f))
        assertTrue(swipe.start(0f, -60f, toolbarAtBottom = true))
        assertFalse(swipe.finish(100f, 50f))
    }

    @Test fun cancellationClearsTheGestureAndCompletionOnlyRunsOnce() {
        assertTrue(swipe.start(0f, -60f, toolbarAtBottom = true))
        swipe.cancel()
        assertFalse(swipe.finish(0f, 50f))
        assertTrue(swipe.start(0f, -60f, toolbarAtBottom = true))
        assertTrue(swipe.finish(0f, 50f))
        assertFalse(swipe.finish(0f, 50f))
        assertTrue(swipe.start(0f, -60f, toolbarAtBottom = true))
        assertFalse(swipe.start(60f, 0f, toolbarAtBottom = true))
        assertFalse(swipe.finish(0f, 50f))
    }
}
