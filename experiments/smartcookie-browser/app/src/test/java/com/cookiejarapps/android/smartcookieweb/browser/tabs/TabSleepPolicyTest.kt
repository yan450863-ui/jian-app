// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.LastMediaAccessState
import mozilla.components.browser.state.state.ReaderState
import mozilla.components.browser.state.state.TabSessionState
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
        assertTrue(TabSleepPolicy.candidates(state, TabSleepPolicy.MIN_IDLE_MS + 100L).isEmpty())
        assertFalse(TabSleepPolicy.maySleep(state, tab, TabSleepPolicy.MIN_IDLE_MS + 100L))
    }
}
