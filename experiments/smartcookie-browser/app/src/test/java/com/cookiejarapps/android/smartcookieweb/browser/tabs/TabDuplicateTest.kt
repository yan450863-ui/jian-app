package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.ReaderState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.feature.tabs.TabsUseCases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabDuplicateTest {
    private val page = ContentState("https://example.test/article", canGoBack = true, canGoForward = true)
    private val tab = TabSessionState(id = "article", content = page)

    @Test fun supportsRegularAndPrivateWebTabsButNotTaskOrIsolatedTabs() {
        assertTrue(tab.canDuplicateTab(null))
        assertTrue(tab.copy(content = page.copy(private = true)).canDuplicateTab(null))
        assertFalse(tab.canDuplicateTab(tab.id))
        assertFalse(tab.copy(contextId = "isolated").canDuplicateTab(null))
        for (url in listOf("about:homepage", "file:///article", "https:///invalid", "https://name@example.test/article")) {
            assertFalse(tab.copy(content = page.copy(url = url)).canDuplicateTab(null))
        }
    }

    @Test fun aChangedPageOrPrivacyModeCannotReuseTheOpenMenu() {
        assertTrue(tab.matchesDuplicateSource(tab.copy(content = page.copy(title = "Article"))))
        assertFalse(tab.copy(id = "other").matchesDuplicateSource(tab))
        assertFalse(tab.copy(contextId = "isolated").matchesDuplicateSource(tab))
        assertFalse(tab.copy(content = page.copy(url = "https://example.test/other")).matchesDuplicateSource(tab))
        assertFalse(tab.copy(content = page.copy(private = true)).matchesDuplicateSource(tab))
    }

    @Test fun acceptsHistoryOnlyAtTheDisplayedAddressAndWithMatchingNavigationBounds() {
        assertTrue(tab.matchesDuplicateHistory(page.url, index = 1, count = 3))
        assertFalse(tab.matchesDuplicateHistory("https://example.test/old", index = 1, count = 3))
        assertFalse(tab.matchesDuplicateHistory(page.url, index = 0, count = 3))
        assertFalse(tab.matchesDuplicateHistory(page.url, index = 2, count = 3))
        assertFalse(tab.matchesDuplicateHistory(page.url, index = 3, count = 3))
        assertFalse(tab.copy(content = page.copy(loading = true)).matchesDuplicateHistory(page.url, 1, 3))
        assertFalse(tab.copy(content = page.copy(hasFormData = true)).matchesDuplicateHistory(page.url, 1, 3))
        assertFalse(tab.copy(readerState = ReaderState(active = true)).matchesDuplicateHistory(page.url, 1, 3))
        assertNull(tab.duplicateSnapshot())
    }

    @Test fun mozillaDuplicationWithoutAUsableSnapshotPreservesPrivateModeAndOpensASeparateTab() {
        val source = tab.copy(content = page.copy(private = true))
        val store = BrowserStore(BrowserState(tabs = listOf(source), selectedTabId = source.id))
        val id = TabsUseCases(store).duplicateTab(source)
        val duplicate = store.state.tabs.single { it.id == id }
        assertNotEquals(source.id, id)
        assertEquals(id, store.state.selectedTabId)
        assertEquals(source.content.url, duplicate.content.url)
        assertTrue(duplicate.content.private)
        assertNull(duplicate.engineState.engineSession)
        assertNull(duplicate.engineState.engineSessionState)
        assertTrue(store.state.tabs.any { it.id == source.id })
    }
}
