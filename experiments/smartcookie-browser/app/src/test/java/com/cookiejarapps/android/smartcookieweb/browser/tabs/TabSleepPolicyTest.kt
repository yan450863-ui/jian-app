// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.action.RestoreCompleteAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.LastMediaAccessState
import mozilla.components.browser.state.state.ReaderState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSleepPolicyTest {
    private val page = ContentState("https://example.test/article", firstContentfulPaint = true)
    private val tab = TabSessionState(id = "article", content = page, lastVisibleAt = 1, createdAt = 1)

    @Test fun preservesPagesWithWorkThatShouldNotBeInterrupted() {
        assertTrue(TabSleepPolicy.pageIsIdle(tab))
        val guardedPages = listOf(
            page.copy(hasFormData = true), page.copy(private = true), page.copy(loading = true),
            page.copy(pictureInPictureEnabled = true), page.copy(isPdf = true),
            page.copy(url = "about:homepage"), page.copy(url = "https://example.test@other.test/"),
        )
        guardedPages.forEach { assertFalse(TabSleepPolicy.pageIsIdle(tab.copy(content = it))) }
        assertFalse(TabSleepPolicy.pageIsIdle(tab.copy(lastMediaAccessState = LastMediaAccessState(mediaSessionActive = true))))
        assertFalse(TabSleepPolicy.pageIsIdle(tab.copy(readerState = ReaderState(active = true))))
    }

    @Test fun aPriorSessionSnapshotWithoutALiveEngineIsNotACandidate() {
        val state = BrowserState(tabs = listOf(tab), restoreComplete = true)
        assertTrue(TabSleepPolicy.candidates(state, TabSleepPolicy.MIN_IDLE_MS + 100L, emptySet()).isEmpty())
        assertFalse(TabSleepPolicy.maySleep(state, tab, TabSleepPolicy.MIN_IDLE_MS + 100L, emptySet()))
    }

    @Test fun keepAliveAcceptsOnlyOpenOrdinaryWebTabs() {
        var saved = emptySet<String>()
        val keepAlive = TabKeepAlive(read = { saved }, write = { saved = it })
        val other = tab.copy(id = "other")
        val privateTab = tab.copy(id = "private", content = page.copy(private = true))
        val home = tab.copy(id = "home", content = page.copy(url = "about:homepage"))
        val store = BrowserStore(BrowserState(tabs = listOf(tab, other, privateTab, home)), listOf(keepAlive))
        val selected = setOf(tab.id, other.id, privateTab.id, home.id, "closed")
        assertFalse(keepAlive.replace(store, selected))
        store.dispatch(RestoreCompleteAction)
        assertTrue(keepAlive.replace(store, selected))
        assertEquals(setOf(tab.id, other.id), keepAlive.ids)
        assertEquals(keepAlive.ids, saved)
        store.dispatch(TabListAction.RemoveTabAction(tab.id))
        assertEquals(setOf(other.id), keepAlive.ids)
        store.dispatch(TabListAction.AddTabAction(tab))
        assertEquals(setOf(other.id), keepAlive.ids)
        assertFalse(tab.id in saved)
        keepAlive.replace(store, emptySet())
        assertTrue(keepAlive.ids.isEmpty())
    }

    @Test fun remembersOnlyTheIdsOfOrdinaryTabsThatWereActuallyRestored() {
        val home = tab.copy(content = page.copy(url = "about:homepage"))
        val privateTab = tab.copy(id = "private", content = page.copy(private = true))
        val isolated = tab.copy(id = "isolated", contextId = "test-container")
        var saved = setOf(tab.id, privateTab.id, isolated.id, "missing")
        val keepAlive = TabKeepAlive(read = { saved }, write = { saved = it })
        val store = BrowserStore(BrowserState(tabs = listOf(home, privateTab, isolated)), listOf(keepAlive))

        assertTrue(keepAlive.ids.isEmpty())
        store.dispatch(RestoreCompleteAction)
        assertEquals(setOf(tab.id), keepAlive.ids)
        assertEquals(keepAlive.ids, saved)
        store.dispatch(TabListAction.RemoveAllNormalTabsAction)
        assertTrue(keepAlive.ids.isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test fun changesOneTabWithoutOverwritingOtherSelections() {
        val other = tab.copy(id = "other")
        var saved = setOf(other.id)
        val keepAlive = TabKeepAlive(read = { saved }, write = { saved = it })
        val store = BrowserStore(BrowserState(tabs = listOf(tab, other)), listOf(keepAlive))

        assertFalse(keepAlive.setProtected(store, tab.id, true))
        store.dispatch(RestoreCompleteAction)
        assertTrue(keepAlive.setProtected(store, tab.id, true))
        assertFalse(keepAlive.setProtected(store, tab.id, true))
        assertEquals(setOf(tab.id, other.id), saved)
        assertTrue(keepAlive.setProtected(store, tab.id, false))
        assertEquals(setOf(other.id), saved)
        assertEquals(setOf(other.id), keepAlive.changes.value)
    }

    @Test fun rejectsClosedPrivateAndIsolatedTabsButCanRemoveProtectionFromAnInternalPage() {
        val privateTab = tab.copy(id = "private", content = page.copy(private = true))
        val isolated = tab.copy(id = "isolated", contextId = "test-container")
        val home = tab.copy(content = page.copy(url = "about:homepage"))
        val keepAlive = TabKeepAlive(read = { setOf(home.id) })
        val store = BrowserStore(BrowserState(tabs = listOf(home, privateTab, isolated)), listOf(keepAlive))

        store.dispatch(RestoreCompleteAction)
        assertFalse(keepAlive.setProtected(store, privateTab.id, true))
        assertFalse(keepAlive.setProtected(store, isolated.id, true))
        assertTrue(keepAlive.setProtected(store, home.id, false))
        assertFalse(keepAlive.setProtected(store, home.id, true))
        store.dispatch(TabListAction.RemoveTabAction(privateTab.id))
        store.dispatch(TabListAction.RemoveTabAction(home.id))
        store.dispatch(TabListAction.AddTabAction(tab))
        assertTrue(keepAlive.setProtected(store, tab.id, true))
        store.dispatch(TabListAction.RemoveTabAction(tab.id))
        assertFalse(keepAlive.setProtected(store, tab.id, true))
        assertTrue(keepAlive.ids.isEmpty())
    }
}
