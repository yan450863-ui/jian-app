package com.cookiejarapps.android.smartcookieweb.downloads

import com.cookiejarapps.android.smartcookieweb.downloads.ac.canCancelFromQueue
import mozilla.components.browser.state.state.content.DownloadState.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadQueueCancelTest {
    @Test fun queueCancelIsLimitedToRunningAndPausedTransfers() {
        assertEquals(setOf(Status.DOWNLOADING, Status.PAUSED), Status.entries.filter { it.canCancelFromQueue() }.toSet())
    }
}
