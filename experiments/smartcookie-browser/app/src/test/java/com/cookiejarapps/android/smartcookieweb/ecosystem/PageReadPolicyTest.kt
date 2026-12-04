package com.cookiejarapps.android.smartcookieweb.ecosystem

import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PageReadPolicyTest {
    private class Document : AutoCloseable {
        var closed = false
        override fun close() { closed = true }
    }

    @Test fun grantsBelongToTheOriginalUidAndCanOnlyBeUsedOnce() {
        val grants = PageReadGrants<Document> { 0L }
        val document = Document()
        val id = grants.issue(400, document)
        assertNull(grants.take(401, id))
        assertSame(document, grants.take(400, id))
        assertFalse(document.closed)
        assertNull(grants.take(400, id))
    }

    @Test fun elapsedDeadlineClosesUnconsumedDocuments() {
        var now = 77L
        val grants = PageReadGrants<Document> { now }
        val document = Document()
        val id = grants.issue(400, document)
        now += PageReadGrants.TTL_MS
        assertNull(grants.take(400, id))
        assertTrue(document.closed)
    }

    @Test fun documentAndPortMustMatchTheApprovedUrl() {
        val url = "https://example.test/read?part=1#heading"
        assertEquals("https://example.test", readableOrigin(url))
        assertNull(readableOrigin("https://user@example.test/"))
        assertNull(readableOrigin("about:homepage"))
        assertTrue(matchesReadDocument(url, url.substringBefore('#'), url))
        assertFalse(matchesReadDocument(url, "https://other.test/", url))
        assertFalse(matchesReadDocument(url, url, "https://example.test/read?part=2#heading"))
    }

    @Test fun onlyNonzeroBoundedScrollDistancesAreAccepted() {
        listOf(-1000, -1, 1, 1000).forEach { assertTrue(validScrollDelta(it)) }
        listOf(Int.MIN_VALUE, -1001, 0, 1001, Int.MAX_VALUE).forEach { assertFalse(validScrollDelta(it)) }
    }

    @Test fun taskCannotBorrowTheForegroundTabOrAnUnselectedBrowser() {
        assertFalse(canUseTaskTab("task", "task"))
        assertFalse(canUseTaskTab("task", null))
        assertTrue(canUseTaskTab("task", "reading"))
    }

    @Test fun selectionAndCloseFallbackSkipTaskUntilReleased() {
        val task = createTab("https://example.test/task", id = "task")
        val reading = createTab("https://example.test/reading", id = "reading", parentId = task.id)
        val other = createTab("https://example.test/other", id = "other")
        var owner: String? = task.id
        val store = BrowserStore(BrowserState(tabs = listOf(task, reading, other), selectedTabId = reading.id),
            listOf(taskTabProtection({ owner }) { error("No popup expected") }))
        store.dispatch(TabListAction.SelectTabAction(task.id))
        assertEquals(reading.id, store.state.selectedTabId)
        store.dispatch(TabListAction.RemoveTabAction(reading.id))
        assertEquals(other.id, store.state.selectedTabId)
        owner = null
        store.dispatch(TabListAction.SelectTabAction(task.id))
        assertEquals(task.id, store.state.selectedTabId)
    }
}
