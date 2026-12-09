// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import mozilla.components.browser.state.state.content.DownloadState
import org.junit.Assert.*
import org.junit.Test

class DownloadRenameJournalTest {
    private val original = DownloadState("https://example.test/file?a=1", fileName = "old.mp4", directoryPath = "/downloads",
        status = DownloadState.Status.COMPLETED)
    private val digest = "a".repeat(64)
    private val entry = DownloadRenameEntry(original.url, original.directoryPath, "old.mp4", "new.mp4", "content://media/7", digest)

    @Test fun aCompletedMoveWithAnOldDatabaseRecordFindsTheRequestedFile() {
        assertEquals("new.mp4", recoveredDownloadName(original, entry, null) { it == "new.mp4" })
    }

    @Test fun aProviderAdjustedNameIsRecoveredThroughTheOriginalUri() {
        assertEquals("new (1).mp4", recoveredDownloadName(original, entry, "new (1).mp4") { it == "new (1).mp4" })
    }

    @Test fun anUnfinishedMoveKeepsTheOriginalNameAndDoesNotAdoptAnUnrelatedTarget() {
        assertEquals("old.mp4", recoveredDownloadName(original, entry, "new.mp4") { it == "old.mp4" })
        assertNull(recoveredDownloadName(original, entry, "new.mp4") { false })
    }

    @Test fun changedTasksAndPrivateTasksAreRejected() {
        assertNull(recoveredDownloadName(original.copy(url = "https://example.test/other"), entry, "new.mp4") { true })
        assertNull(recoveredDownloadName(original.copy(directoryPath = "/other"), entry, "new.mp4") { true })
        assertNull(recoveredDownloadName(original.copy(private = true), entry, "new.mp4") { true })
        assertNull(recoveredDownloadName(original.copy(status = DownloadState.Status.DOWNLOADING), entry, "new.mp4") { true })
    }

    @Test fun journalSurvivesRecreationAndIsBoundToTheFullOriginalUrl() {
        val bytes = mutableMapOf<String, ByteArray>()
        fun repository() = DownloadRenameJournal(bytes::get) { id, value ->
            if (value == null) bytes.remove(id) else bytes[id] = value
            true
        }
        assertTrue(repository().begin(original, "new.mp4", "content://media/7", digest))
        assertEquals(entry, repository().entry(original))
        assertNull(repository().entry(original.copy(url = "https://example.test/file?a=2")))
        repository().remove(original.id)
        assertTrue(bytes.isEmpty())
    }

    @Test fun diskFailuresPreventTheMoveAndPrivateIntentIsNotPersisted() {
        val journal = DownloadRenameJournal({ null }) { _, _ -> false }
        assertFalse(journal.begin(original, "new.mp4", "content://media/7", digest))
        assertTrue(journal.begin(original.copy(private = true), "new.mp4", "content://media/7", digest))
    }
}
