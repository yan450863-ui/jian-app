// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import mozilla.components.browser.state.state.content.DownloadState
import org.junit.Assert.*
import org.junit.Test

class DownloadFailuresTest {
    @Test fun httpFailuresGiveAUsefulRecoveryDirection() {
        assertEquals(DownloadFailureReason.Access, downloadFailureReason(DownloadHttpException(403)))
        assertEquals(DownloadFailureReason.Access, downloadFailureReason(DownloadHttpException(401)))
        assertEquals(DownloadFailureReason.Missing, downloadFailureReason(DownloadHttpException(410)))
        assertEquals(DownloadFailureReason.Server, downloadFailureReason(DownloadHttpException(503)))
        assertEquals(DownloadFailureReason.Timeout, downloadFailureReason(DownloadHttpException(504)))
    }

    @Test fun storageNetworkAndIncompleteBodiesAreNotConfused() {
        assertEquals(DownloadFailureReason.Space, downloadFailureReason(IOException("write failed: ENOSPC")))
        assertEquals(DownloadFailureReason.Permission, downloadFailureReason(SecurityException()))
        assertEquals(DownloadFailureReason.Timeout, downloadFailureReason(SocketTimeoutException()))
        assertEquals(DownloadFailureReason.Network, downloadFailureReason(UnknownHostException()))
        assertEquals(DownloadFailureReason.Storage, downloadFailureReason(DownloadStorageException(IOException())))
        assertEquals(DownloadFailureReason.Storage, downloadFailureReason(IOException(), saving = true))
        assertEquals(DownloadFailureReason.Incomplete, downloadFailureReason(DownloadIncompleteException()))
        assertEquals(DownloadFailureReason.Other, downloadFailureReason(IllegalStateException()))
    }

    @Test fun normalFailuresSurviveRestartButNeverAttachToAnotherUrl() {
        val data = mutableMapOf<String, String>()
        fun repository() = DownloadFailures(data::get, { id, value ->
            if (value == null) data.remove(id) else data[id] = value
        }, data::clear)
        val task = DownloadState("https://example.test/file?a=1", directoryPath = "/downloads", status = DownloadState.Status.FAILED)
        repository().remember(task, DownloadFailureReason.Access)
        val restored = repository()
        assertEquals(DownloadFailureReason.Access, restored.reason(task))
        assertNull(restored.reason(task.copy(url = "https://example.test/file?a=2")))
        assertNull(restored.reason(task.copy(status = DownloadState.Status.COMPLETED)))
        restored.remove(task.id)
        assertTrue(data.isEmpty())
    }

    @Test fun privateFailuresAreNeverWrittenAndDisappearWithTheProcess() {
        val task = DownloadState("https://example.test/private", private = true, directoryPath = "/downloads",
            status = DownloadState.Status.FAILED)
        val failures = DownloadFailures({ error("Private read") }, { _, _ -> error("Private write") }, {})
        failures.remember(task, DownloadFailureReason.Network)
        assertEquals(DownloadFailureReason.Network, failures.reason(task))
        assertNull(DownloadFailures({ null }, { _, _ -> }, {}).reason(task))
    }
}
