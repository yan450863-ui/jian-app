package com.cookiejarapps.android.smartcookieweb.components.toolbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JianTranslationMemoryTest {
    @Test fun revisitedPageSurvivesSixthEntryAndTabsRemainIndependent() {
        val memory = JianTranslationMemory()
        for (index in 1..5) memory.remember("first", "page$index", "fr", index)
        assertEquals(1, memory.status("first", "page1", "fr"))
        memory.remember("other", "page1", "fr", 9)
        assertEquals(9, memory.status("other", "page1", "fr"))
        assertEquals(1, memory.status("first", "page1", "fr"))
        assertNull(memory.status("first", "page2", "fr"))
        assertNull(memory.status("first", "page1", "de"))
    }

    @Test fun reportFromPreviousDocumentIsIgnoredUntilNewDetectionArrives() {
        val document = JianTranslationDocument()
        val session = Any()
        val old = Any()
        val fresh = Any()
        assertTrue(document.accepts(session, "https://example.test/one", false, old))
        assertFalse(document.accepts(session, "https://example.test/one", true, old))
        assertFalse(document.accepts(session, "https://example.test/two", false, old))
        assertTrue(document.accepts(session, "https://example.test/two", false, fresh))
        assertTrue(document.accepts(session, "https://example.test/two#heading", false, fresh))
    }

    @Test fun sameUrlReloadStillRequiresAReportFromTheNewDocument() {
        val document = JianTranslationDocument()
        val session = Any()
        val url = "https://example.test/"
        val old = Any()
        assertTrue(document.accepts(session, url, false, old))
        assertFalse(document.accepts(session, url, true, old))
        assertFalse(document.accepts(session, url, false, old))
        assertTrue(document.accepts(session, url, false, Any()))
    }
}
