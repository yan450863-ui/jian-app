package com.cookiejarapps.android.smartcookieweb.downloads

import mozilla.components.browser.state.state.content.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSourceHostTest {
    @Test fun showsTheActualHostWithoutCredentialsPathOrParameters() {
        assertEquals("files.example.test", downloadSourceHost(
            "HTTPS://display-only.example@files.example.test:443/folder/file.zip?view=full#fragment",
        ))
    }

    @Test fun preservesNonDefaultPortsAndIpv6Brackets() {
        assertEquals("[2001:db8::1]:8080", downloadSourceHost("http://[2001:db8::1]:8080/file"))
        assertEquals("files.example.test", downloadSourceHost("http://files.example.test:80/file"))
    }

    @Test fun omitsUnparseableAndNonWebSources() {
        assertNull(downloadSourceHost("blob:https://files.example.test/id"))
        assertNull(downloadSourceHost("https://files.example.test:65536/file"))
        assertNull(downloadSourceHost("https://invalid host/file"))
    }

    @Test fun labelsOnlySameNamesWithDifferentKnownSources() {
        val downloads = listOf(
            task("first", "report.zip", "https://files.example.test/a?view=1"),
            task("second", "REPORT.zip", "https://docs.example.test/b"),
            task("unknown", "report.zip", "blob:https://other.example.test/id"),
            task("unique", "notes.zip", "https://docs.example.test/c"),
        )
        assertEquals(mapOf("first" to "files.example.test", "second" to "docs.example.test"), duplicateDownloadSources(downloads))
    }

    @Test fun sameHostAndSeparateBrowsingModesDoNotTriggerLabels() {
        val downloads = listOf(
            task("first", "report.zip", "https://files.example.test/a"),
            task("second", "report.zip", "https://FILES.example.test/b"),
            task("private", "report.zip", "https://private.example.test/c", privateMode = true),
        )
        assertTrue(duplicateDownloadSources(downloads).isEmpty())
    }

    private fun task(id: String, name: String, url: String, privateMode: Boolean = false) =
        DownloadState(url = url, fileName = name, directoryPath = "test-downloads", id = id, private = privateMode)
}
