package com.cookiejarapps.android.smartcookieweb.components.toolbar

import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.content.HistoryState
import mozilla.components.concept.engine.history.HistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JianTabNavigationHistoryTest {
    private val entries = List(60) { HistoryItem(title = "Same page", uri = "https://example.test/") }
    private val history = HistoryState(entries, currentIndex = 30)

    @Test fun jumpRowsKeepOriginalIndicesEvenWhenUrlsRepeat() {
        assertEquals((29 downTo 6).toList(), navigationHistoryIndices(history, forward = false))
        assertEquals((31..54).toList(), navigationHistoryIndices(history, forward = true))
        assertTrue(navigationHistoryIndices(history.copy(currentIndex = entries.size), forward = false).isEmpty())
        assertTrue(navigationHistoryIndices(history.copy(currentIndex = 0), forward = false).isEmpty())
        assertTrue(navigationHistoryIndices(history.copy(currentIndex = entries.lastIndex), forward = true).isEmpty())
    }

    @Test fun selectionCannotReuseAnOlderTabOrHistorySnapshot() {
        val content = ContentState("https://example.test/", history = history)
        val tab = TabSessionState(id = "active", content = content)
        assertTrue(tab.matchesHistorySource(tab))
        assertFalse(tab.copy(id = "other").matchesHistorySource(tab))
        assertFalse(tab.copy(content = content.copy(private = true)).matchesHistorySource(tab))
        assertFalse(tab.copy(content = content.copy(loading = true)).matchesHistorySource(tab))
        assertFalse(tab.copy(content = content.copy(history = history.copy(currentIndex = 28))).matchesHistorySource(tab))
    }

    @Test fun cachedHistoryMustAgreeWithCurrentUrlAndNavigationBounds() {
        val tab = TabSessionState(id = "active", content = ContentState(
            "https://example.test/", canGoBack = true, canGoForward = true,
        ))
        assertTrue(history.matchesPage(tab))
        assertFalse(history.copy(currentIndex = entries.lastIndex).matchesPage(tab))
        assertFalse(history.matchesPage(tab.copy(content = tab.content.copy(url = "https://other.test/"))))
    }
}
