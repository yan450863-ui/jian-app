// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabOrderTest {
    private fun tab(id: String, private: Boolean = false) =
        TabSessionState(id = id, content = ContentState("https://example.test/$id", private = private), createdAt = 0)

    @Test fun reordersThroughMozillaWithoutChangingSelectedSessionOrOtherGroupOrder() {
        val selected = tab("b")
        val store = BrowserStore(BrowserState(tabs = listOf(tab("a"), tab("p", true), selected,
            tab("q", true), tab("c"), tab("d")), selectedTabId = selected.id))
        val order = TabOrder(listOf("a", "b", "c", "d"))
        assertTrue(order.move(3, 0))
        assertTrue(order.move(2, 3))
        assertTrue(order.applyTo(store, privateGroup = false))
        assertEquals(listOf("d", "a", "c", "b"), store.state.tabs.filterNot { it.content.private }.map { it.id })
        assertEquals(listOf("p", "q"), store.state.tabs.filter { it.content.private }.map { it.id })
        assertEquals("b", store.state.selectedTabId)
        assertSame(selected, store.state.tabs.first { it.id == "b" })
    }

    @Test fun staleDialogCannotOverwriteNewTabsOrTheirOrder() {
        val store = BrowserStore(BrowserState(tabs = listOf(tab("a"), tab("b")), selectedTabId = "a"))
        val order = TabOrder(listOf("a", "b"))
        assertTrue(order.move(0, 1))
        store.dispatch(TabListAction.AddTabAction(tab("c")))
        val prior = store.state
        assertFalse(order.applyTo(store, privateGroup = false))
        assertSame(prior, store.state)
    }
}
