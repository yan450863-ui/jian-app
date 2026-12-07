// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import mozilla.components.browser.state.state.content.DownloadState
import org.junit.Assert.*
import org.junit.Test

class DownloadRenamerTest {
    private val done = DownloadState("https://example.test/file", fileName = "old.mp4", directoryPath = "/downloads",
        status = DownloadState.Status.COMPLETED)

    @Test fun commitUsesTheActualProviderNameOnlyAfterSuccessfulRename() {
        val files = mutableSetOf("old.mp4")
        var recorded = "old.mp4"
        val result = renameCompletedDownload(done, "new", files::contains, { old, new ->
            assertEquals("new.mp4", new)
            files.remove(old); files.add("new (1).mp4"); "new (1).mp4"
        }, { recorded = it })
        assertEquals(DownloadRenameResult.Done, result)
        assertEquals("new (1).mp4", recorded)
        assertEquals(setOf(recorded), files)
    }
    @Test fun conflictingNameNeverOverwritesAnExistingFile() {
        assertEquals(DownloadRenameResult.Exists, renameCompletedDownload(done, "exists.mp4",
            { true }, { _, _ -> error("Must not move") }, { error("Must not commit") }))
    }
    @Test fun missingOriginalDoesNotAdoptAnUnrelatedTarget() {
        assertEquals(DownloadRenameResult.Missing, renameCompletedDownload(done, "new.mp4",
            { it == "new.mp4" }, { _, _ -> error("Must not move") }, { error("Must not commit") }))
    }
    @Test fun failedFilesystemOperationLeavesTheRecordAlone() {
        assertEquals(DownloadRenameResult.Failed, renameCompletedDownload(done, "new.mp4",
            { it == "old.mp4" }, { _, _ -> null }, { error("Must not commit") }))
    }
    @Test fun activeDownloadsAndInvalidNamesCannotBeRenamed() {
        val move: (String, String) -> String? = { _, _ -> error("Must not move") }
        assertEquals(DownloadRenameResult.Failed, renameCompletedDownload(done.copy(status = DownloadState.Status.DOWNLOADING),
            "new.mp4", { true }, move, {}))
        assertEquals(DownloadRenameResult.Invalid, renameCompletedDownload(done, "../escape", { true }, move, {}))
        assertEquals(DownloadRenameResult.Done, renameCompletedDownload(done, "old.mp4", { true }, move, {}))
    }
}
