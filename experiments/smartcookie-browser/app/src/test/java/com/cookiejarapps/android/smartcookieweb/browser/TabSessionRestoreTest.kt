// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.TabSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSessionRestoreTest {
    private val normal = TabSessionState(id = "normal", content = ContentState("https://example.test/"))
    private val privateTab = TabSessionState(id = "private", content = ContentState("about:blank", private = true))

    @Test fun livePrivateSelectionSurvivesRecreationAndIsNotSavedAsTheStartupSelection() {
        val recent = normal.copy(id = "recent", lastAccess = 200)
        val live = BrowserState(tabs = listOf(recent, privateTab, normal), selectedTabId = privateTab.id)
        assertSame(privateTab, live.tabForRestore())
        val snapshot = live.forSessionSnapshot()
        assertEquals(recent.id, snapshot.selectedTabId)
        assertEquals(listOf(recent, normal), snapshot.tabs)
        assertEquals(privateTab.id, live.selectedTabId)
    }

    @Test fun privateOnlySnapshotIsEmpty() {
        val snapshot = BrowserState(tabs = listOf(privateTab), selectedTabId = privateTab.id).forSessionSnapshot()
        assertEquals(emptyList<TabSessionState>(), snapshot.tabs)
        assertNull(snapshot.selectedTabId)
    }

    @Test fun missingSelectionReusesAnExistingTabAndOnlyEmptyStateNeedsAHomeTab() {
        val tabs = BrowserState(tabs = listOf(normal, privateTab))
        assertSame(normal, tabs.tabForRestore())
        assertSame(privateTab, tabs.copy(tabs = listOf(privateTab)).tabForRestore())
        assertNull(BrowserState().tabForRestore())
        val selected = tabs.copy(selectedTabId = normal.id)
        assertEquals(normal.id, selected.forSessionSnapshot().selectedTabId)
    }

    @Test fun currentPageSnapshotIsReusedOnlyWhenItsAddressMatchesTheClosedPage() {
        val pageUrl = "https://example.test/article"

        assertTrue(snapshotMatchesCurrentPage(pageUrl, pageUrl))
        assertFalse(snapshotMatchesCurrentPage("https://example.test/previous", pageUrl))
        assertFalse(snapshotMatchesCurrentPage(null, pageUrl))
    }
}
