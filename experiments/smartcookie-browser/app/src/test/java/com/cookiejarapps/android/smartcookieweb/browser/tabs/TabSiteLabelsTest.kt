package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.state.recover.toRecoverableTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSiteLabelsTest {
    @Test fun returnsOnlyHostsForMatchingTitlesAtDifferentSites() {
        val first = createTab("https://news.example.test/story?token=demo", id = "first", title = "Daily news")
        val second = createTab("https://reader.example.test/another#top", id = "second", title = " daily NEWS ")
        val unrelated = createTab("https://reader.example.test/search", id = "other", title = "Search")

        assertEquals(mapOf("first" to "news.example.test", "second" to "reader.example.test"),
            tabSiteLabels(listOf(first, second, unrelated)))
        assertTrue(tabSiteLabels(listOf(first, unrelated)).isEmpty())
    }

    @Test fun excludesSameHostInternalPagesAndUntitledPages() {
        val tabs = listOf(
            createTab("https://one.example.test/first", title = "Same"),
            createTab("https://ONE.example.test/second", title = "Same"),
            createTab("about:homepage", title = "Same"),
            createTab("https://second.example.test/"),
            createTab("https://third.example.test/"),
        )

        assertTrue(tabSiteLabels(tabs).isEmpty())
    }

    @Test fun recentEntriesOnlyLabelCrossHostTitleCollisions() {
        val entries = listOf(
            createTab("https://shop.example.test/cart?session=demo", id = "cart", title = "Checkout"),
            createTab("https://tickets.example.test/checkout#payment", id = "tickets", title = " checkout "),
            createTab("https://shop.example.test/offer", id = "offer", title = "Offer"),
        ).map { it.toRecoverableTab() }

        assertEquals(mapOf("cart" to "shop.example.test", "tickets" to "tickets.example.test"), recentlyClosedSiteLabels(entries))
        assertTrue(recentlyClosedSiteLabels(entries.takeLast(2)).isEmpty())
    }
}
