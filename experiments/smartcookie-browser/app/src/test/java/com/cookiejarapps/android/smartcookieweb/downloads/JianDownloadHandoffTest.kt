package com.cookiejarapps.android.smartcookieweb.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JianDownloadHandoffTest {
    @Test fun keepsQueryAndRawPathButDropsBrowserFragment() {
        val download = "https://example.test/files/a%20b?ticket=a%2Fb&part=1"
        assertEquals(download, JianDownloadHandoff.publicUrl("$download#preview", privateMode = false))
    }

    @Test fun rejectsPrivatePagesAndUnsupportedUrls() {
        assertNull(JianDownloadHandoff.publicUrl("https://example.test/file", privateMode = true))
        listOf("blob:https://example.test/id", "https://user@example.test/file", "file:///local", "https://example.test:65536/file")
            .forEach { assertNull(JianDownloadHandoff.publicUrl(it, privateMode = false)) }
    }
}
