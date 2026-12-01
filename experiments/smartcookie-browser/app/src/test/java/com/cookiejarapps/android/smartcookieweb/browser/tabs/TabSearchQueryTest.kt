// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import org.junit.Assert.assertFalse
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
}
