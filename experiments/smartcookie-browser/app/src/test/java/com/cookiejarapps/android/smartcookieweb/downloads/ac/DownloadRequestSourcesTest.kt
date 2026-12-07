// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads.ac

import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.state.content.DownloadState.Status
import org.junit.Assert.*
import org.junit.Test

class DownloadRequestSourcesTest {
    private val saved = mutableMapOf<String, String>()
    private val page = "https://example.test/watch?ticket=a%2Fb&part=1"
    private val task = DownloadState("https://example.test/media?file=a%2Fb", referrerUrl = "$page#player",
        directoryPath = "/downloads", status = Status.FAILED)
    private fun reopen() = DownloadRequestSources(saved::get, { id, value ->
        if (value == null) saved.remove(id) else saved[id] = value
    }, saved::clear)

    @Test fun retryAfterReopeningRetainsTheExactSourceQuery() {
        reopen().remember(task)

        val restored = reopen().restore(task.copy(referrerUrl = null))

        assertEquals(page, restored.referrerUrl)
        assertEquals(task.url, restored.url)
        assertEquals(Status.FAILED, restored.status)
    }

    @Test fun anIdCannotApplyItsSourceToAnotherDownloadUrl() {
        reopen().remember(task)
        val other = task.copy(url = "https://another.test/file", referrerUrl = null)

        assertNull(reopen().restore(other).referrerUrl)
        assertTrue(saved.isEmpty())
    }

    @Test fun privateAndNonHttpDownloadsNeverRetainSources() {
        reopen().remember(task.copy(private = true))
        reopen().remember(task.copy(url = "blob:https://example.test/video"))
        reopen().remember(task.copy(referrerUrl = "https://user@example.test/"))

        assertTrue(saved.isEmpty())
        reopen().remember(task)
        assertNull(reopen().restore(task.copy(private = true, referrerUrl = null)).referrerUrl)
        assertTrue(saved.isEmpty())
    }

    @Test fun completionCancellationAndExplicitRemovalForgetSources() {
        val store = reopen()
        for (terminal in listOf(Status.COMPLETED, Status.CANCELLED)) {
            store.remember(task)
            store.remember(task.copy(status = terminal))
            assertTrue(saved.isEmpty())
        }
        store.remember(task)
        store.remove(task.id)
        assertTrue(saved.isEmpty())
        store.remember(task)
        store.remember(task.copy(id = "another-task"))
        store.removeAll()
        assertTrue(saved.isEmpty())
    }

    @Test fun malformedOrUnknownRecordsAreIgnoredAndRemoved() {
        for (value in listOf("", "2\n${task.url}\n$page", "1\n${task.url}\nfile:///local",
            "1\n${task.url}\n$page\nInjected: value")) {
            saved[task.id] = value
            assertNull(reopen().restore(task.copy(referrerUrl = null)).referrerUrl)
            assertTrue(saved.isEmpty())
        }
    }

    @Test fun progressOnlyUpdatesDoNotRewriteTheSameRequestContext() {
        var writes = 0
        val store = DownloadRequestSources(saved::get, { id, value ->
            writes++
            if (value == null) saved.remove(id) else saved[id] = value
        }, saved::clear)
        store.remember(task)
        store.remember(task.copy(currentBytesCopied = 1024))
        assertEquals(1, writes)
        store.remember(task.copy(referrerUrl = null))
        assertTrue(saved.isEmpty())
    }
}
