package com.cookiejarapps.android.smartcookieweb.ecosystem

import com.cookiejarapps.android.smartcookieweb.browser.spaces.BrowseSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.feature.tabs.TabsUseCases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PageReadPolicyTest {
    @Test fun historyChangeRequiresBoundSenderAndExactCurrentDocument() {
        val from = "https://github.com/example/project/edit"
        val to = "https://github.com/example/project?tab=readme"
        assertTrue(matchesReadDocument(to, from, to, from))
        assertFalse(matchesReadDocument(to, from, to))
        assertFalse(matchesReadDocument(to, from, from, from))
        assertFalse(matchesReadDocument(to, from, to, from + "2"))
        assertFalse(matchesReadDocument("https://other.test/", from, "https://other.test/", from))
    }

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

    @Test fun authorizationStatusDoesNotConsumeOrCloseGrants() {
        val grants = PageReadGrants<Document> { 0L }
        val document = Document()
        val id = grants.issue(400, document)
        assertFalse(grants.hasUnexpired(401))
        assertTrue(grants.hasUnexpired(400))
        assertFalse(document.closed)
        assertSame(document, grants.take(400, id))
        assertFalse(grants.hasUnexpired(400))
        val second = Document()
        grants.issue(400, second)
        assertTrue(grants.clear())
        assertTrue(second.closed)
        assertFalse(grants.hasUnexpired(400))
    }

    @Test fun onlyMissingAddressCanOpenABlankTask() {
        assertEquals(BLANK_TASK_URL, backgroundTaskUrl(null))
        assertEquals(BLANK_TASK_URL, backgroundTaskUrl(""))
        assertEquals("https://example.test/news", backgroundTaskUrl("https://example.test/news"))
        listOf(BLANK_TASK_URL, "about:homepage", "http://example.test/", "https://user@example.test/", " ")
            .forEach { assertNull(backgroundTaskUrl(it)) }
    }

    @Test fun blankTaskOnEmptyStoreKeepsHomeSelectedAndReturnsNoActionTargets() = runBlocking {
        val reader = EcosystemPageRead(this)
        val store = BrowserStore(BrowserState(restoreComplete = true), listOf(reader.protectTaskTab))
        val tabs = TabsUseCases(store, Dispatchers.Unconfined, Dispatchers.Unconfined)
        val (status, session) = reader.openBackground(400, null, store, tabs, BrowseSpace.GENERAL)
        assertEquals("LOADING", status)
        val taskId = requireNotNull(reader.temporaryTabId)
        val token = requireNotNull(session)
        assertEquals("about:homepage", store.state.tabs.single { it.id == store.state.selectedTabId }.content.url)
        assertTrue(store.state.tabs.single { it.id == taskId }.isBackgroundTaskTab())
        // Gecko's default context preserves ordinary website cookies and local storage.
        assertNull(store.state.tabs.single { it.id == taskId }.contextId)
        assertFalse(store.state.tabs.single { it.id == taskId }.content.private)
        val snapshot = reader.snapshot(400, token, store)
        assertEquals("OK", snapshot.status)
        assertEquals("", snapshot.text)
        assertEquals("jian_browser_open", snapshot.nextAction)
        assertTrue(snapshot.targets.isEmpty())
        assertEquals("PERMISSION", reader.snapshot(401, token, store).status)
        assertEquals("PERMISSION", reader.scroll(400, token, 200, store).status)
        assertEquals("OK", reader.revoke(400, token))
        assertEquals("about:homepage", store.state.tabs.single().content.url)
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

    @Test fun successfulTaskActivityRenewsTheIdleLeaseWithoutRevivingExpiredAccess() {
        var now = 0L
        val lease = TaskControlLease { now }
        now = 70_000L
        assertTrue(lease.remaining > 0)
        assertTrue(lease.renew())
        now = TaskControlLease.IDLE_MS + 1
        assertTrue(lease.remaining > 0)
        now = lease.expires
        assertFalse(lease.renew())
        assertEquals(0L, lease.remaining)
    }

    @Test fun taskIdentityDoesNotRequireAnIsolatedWebsiteContext() {
        assertTrue(createTab("https://example.test", id = "sugardot-background-task").isBackgroundTaskTab())
        assertTrue(createTab("https://example.test", contextId = "sugardot-background-legacy").isBackgroundTaskTab())
        assertFalse(createTab("https://example.test", id = "ordinary").isBackgroundTaskTab())
    }

    @Test fun onlyNonzeroBoundedScrollDistancesAreAccepted() {
        listOf(-1000, -1, 1, 1000).forEach { assertTrue(validScrollDelta(it)) }
        listOf(Int.MIN_VALUE, -1001, 0, 1001, Int.MAX_VALUE).forEach { assertFalse(validScrollDelta(it)) }
    }

    @Test fun selectedExistingTabNeedsAnExplicitlyOfferedHandoff() {
        assertEquals(ExistingTabGrantRoute.HANDOFF_SELECTED, existingTabGrantRoute("github", "github", "github"))
        assertEquals(ExistingTabGrantRoute.GRANT_INACTIVE, existingTabGrantRoute("github", "github", "home"))
        assertEquals(ExistingTabGrantRoute.GRANT_INACTIVE, existingTabGrantRoute("github", "home", "home"))
        assertEquals(ExistingTabGrantRoute.STALE, existingTabGrantRoute("github", "home", "github"))
        assertEquals(ExistingTabGrantRoute.STALE, existingTabGrantRoute("github", "home", null))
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
