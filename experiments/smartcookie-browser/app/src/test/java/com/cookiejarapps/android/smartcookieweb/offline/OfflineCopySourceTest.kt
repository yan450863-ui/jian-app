package com.cookiejarapps.android.smartcookieweb.offline

import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.ReaderState
import mozilla.components.browser.state.state.TabSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineCopySourceTest {
    private val source = "https://example.test/article?edition=2#chapter"
    private val page = TabSessionState(id = "article", content = ContentState(source))

    @Test fun usesTheExactSavedUrlForBothWebAndReaderModes() {
        assertEquals(source, page.offlineCopySource())
        assertEquals(source, page.copy(readerState = ReaderState(active = true, activeUrl = source)).offlineCopySource())
    }

    @Test fun requiresReaderModeToHaveConfirmedTheSameOriginalPage() {
        assertNull(page.copy(readerState = ReaderState(active = true)).offlineCopySource())
        assertNull(page.copy(readerState = ReaderState(active = true, activeUrl = source.substringBefore('#'))).offlineCopySource())
        assertNull(page.copy(content = ContentState("moz-extension://reader/page.html"),
            readerState = ReaderState(active = true, activeUrl = source)).offlineCopySource())
    }

    @Test fun excludesPrivateIsolatedLoadingAndNonWebPages() {
        assertNull(page.copy(content = page.content.copy(private = true)).offlineCopySource())
        assertNull(page.copy(contextId = "isolated").offlineCopySource())
        assertNull(page.copy(content = page.content.copy(loading = true)).offlineCopySource())
        assertNull(page.copy(content = ContentState("about:homepage")).offlineCopySource())
        assertNull(page.copy(content = ContentState("https://user@example.test/article")).offlineCopySource())
    }
}
