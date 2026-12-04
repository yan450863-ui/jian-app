// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.createTab
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSearchQueryTest {
    @Test fun searchesEveryTermAcrossTitleAndAddress() {
        val query = TabSearchQuery("  浏览器\u3000EXAMPLE.test  ")
        assertTrue(query.matches("简浏览器设计", "https://example.test/spec"))
        assertFalse(query.matches("简浏览器设计", "https://other.test/spec"))
        assertFalse(query.matches("简应用设计", "https://example.test/spec"))
    }

    @Test fun blankQueryAndAddressOnlyTab() {
        assertTrue(TabSearchQuery(" \t\u3000").matches("", "about:blank"))
        assertTrue(TabSearchQuery("SPEC?ID=2").matches("", "https://example.test/spec?id=2"))
        assertFalse(TabSearchQuery("其他").matches("", "about:blank"))
    }

    @Test fun onlyVisibleUniqueMatchInCurrentGroupCanBeOpenedFromSearch() {
        val query = TabSearchQuery("example.test")
        val regular = createTab("https://example.test/guide", id = "regular")
        val privateTab = createTab("https://example.test/private", id = "private", private = true)
        val tabs = listOf(regular, privateTab)
        assertSame(regular, query.confirmedSingleResult(regular, tabs, false, "Home"))
        assertSame(privateTab, query.confirmedSingleResult(privateTab, tabs, true, "Home"))
        assertNull(query.confirmedSingleResult(regular, tabs, true, "Home"))
        assertNull(query.confirmedSingleResult(null, tabs, false, "Home"))
        assertNull(TabSearchQuery("\u3000").confirmedSingleResult(regular, tabs, false, "Home"))
    }

    @Test fun staleOrNewlyAmbiguousResultDoesNotOpen() {
        val query = TabSearchQuery("example.test")
        val shown = createTab("https://example.test/guide", id = "shown")
        val changed = createTab("https://example.test/changed", id = shown.id)
        val other = createTab("https://example.test/other", id = "other")
        assertNull(query.confirmedSingleResult(shown, listOf(changed), false, "Home"))
        assertNull(query.confirmedSingleResult(shown, listOf(other), false, "Home"))
        assertNull(query.confirmedSingleResult(shown, listOf(shown, other), false, "Home"))
    }
}
