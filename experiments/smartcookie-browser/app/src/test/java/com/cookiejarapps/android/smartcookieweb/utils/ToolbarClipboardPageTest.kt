package com.cookiejarapps.android.smartcookieweb.utils

import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.ReaderState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.createCustomTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolbarClipboardPageTest {
    private val url = "https://example.test/article?utm_source=news#part"
    private val tab = TabSessionState(id = "article", content = ContentState(url))

    @Test fun snapshotChangesWithTabAddressOrPrivacyEvenIfOtherFieldsMatch() {
        val other = tab.copy(id = "other")
        val state = BrowserState(tabs = listOf(tab, other), selectedTabId = tab.id)
        val shown = state.toolbarClipboardPage(null)

        assertEquals(ToolbarClipboardPage(tab.id, url, false), shown)
        assertNotEquals(shown, state.copy(selectedTabId = other.id).toolbarClipboardPage(null))
        assertNotEquals(shown, state.copy(tabs = listOf(tab.copy(content = tab.content.copy(url = "$url-2"))))
            .toolbarClipboardPage(null))
        assertNotEquals(shown, state.copy(tabs = listOf(tab.copy(content = tab.content.copy(private = true))))
            .toolbarClipboardPage(null))
        assertNull(state.copy(tabs = emptyList(), selectedTabId = null).toolbarClipboardPage(null))
    }

    @Test fun activeReaderUsesItsOriginalAddressAndAnInactiveReaderDoesNot() {
        val reader = tab.copy(content = tab.content.copy(url = "about:reader"),
            readerState = ReaderState(active = true, activeUrl = url))
        val state = BrowserState(tabs = listOf(reader), selectedTabId = reader.id)

        assertEquals(url, state.toolbarClipboardPage(null)?.url)
        assertEquals("about:reader", state.copy(tabs = listOf(reader.copy(readerState = reader.readerState.copy(active = false))))
            .toolbarClipboardPage(null)?.url)
    }

    @Test fun aMissingCustomTabCannotFallBackToTheSelectedTab() {
        val custom = createCustomTab("https://example.test/custom")
        val state = BrowserState(tabs = listOf(tab), customTabs = listOf(custom), selectedTabId = tab.id)

        assertEquals(ToolbarClipboardPage(custom.id, custom.content.url, false), state.toolbarClipboardPage(custom.id))
        assertNull(state.toolbarClipboardPage("closed"))
    }
}
