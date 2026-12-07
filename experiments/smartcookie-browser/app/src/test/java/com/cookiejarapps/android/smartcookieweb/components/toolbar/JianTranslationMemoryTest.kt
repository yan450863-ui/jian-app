package com.cookiejarapps.android.smartcookieweb.components.toolbar

import mozilla.components.concept.engine.translate.TranslationPair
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

    @Test fun skippedModelIsScopedToPageAndTargetAndCanBeRetried() {
        val memory = JianTranslationMemory()
        val model = TranslationPair("fr", "en")
        memory.remember("first", "same", "en", 1, model)
        memory.remember("other", "same", "en", 2, model)
        memory.forgetSkippedModel("first", "same", "de")
        assertEquals(model, memory.skippedModel("first", "same", "en"))
        assertNull(memory.skippedModel("first", "different", "en"))
        assertNull(memory.skippedModel("first", "same", "de"))

        memory.forgetSkippedModel("first", "same", "en")
        assertNull(memory.status("first", "same", "en"))
        assertEquals(model, memory.skippedModel("other", "same", "en"))

        memory.remember("other", "same", "en", 3)
        assertEquals(3, memory.status("other", "same", "en"))
        assertNull(memory.skippedModel("other", "same", "en"))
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

    @Test fun sectionLinksShareOneTranslationRecord() {
        val memory = JianTranslationMemory()
        val article = "https://example.test/article"
        val model = TranslationPair("fr", "en")
        for (index in 1..4) memory.remember("tab", "page$index", "en", index)
        memory.remember("tab", "$article#start", "en", 5)
        memory.remember("tab", "$article#end", "en", 6, model)

        assertEquals(1, memory.status("tab", "page1", "en"))
        assertEquals(6, memory.status("tab", article, "en"))
        assertEquals(model, memory.skippedModel("tab", "$article#start", "en"))
        memory.forgetSkippedModel("tab", "$article#start", "en")
        assertNull(memory.status("tab", "$article#end", "en"))
    }

    @Test fun hashRoutesAndDistinctQueryStringsStaySeparate() {
        val memory = JianTranslationMemory()
        val page = "https://example.test/"
        memory.remember("tab", "$page#/one", "en", 1)
        memory.remember("tab", "$page#!/two", "en", 2)
        memory.remember("tab", "$page?article=one#heading", "en", 3)

        assertEquals(1, memory.status("tab", "$page#/one", "en"))
        assertEquals(2, memory.status("tab", "$page#!/two", "en"))
        assertEquals(3, memory.status("tab", "$page?article=one", "en"))
        assertNull(memory.status("tab", page, "en"))
        assertNull(memory.status("tab", "$page?article=two", "en"))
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

    @Test fun hashRouteNavigationRequiresLanguageDetectionForTheNewArticle() {
        for (routePrefix in listOf("#/", "#!/")) {
            val document = JianTranslationDocument()
            val session = Any()
            val oldReport = Any()
            val newReport = Any()
            val firstArticle = "https://example.test/${routePrefix}first"
            val secondArticle = "https://example.test/${routePrefix}second"

            assertTrue(document.accepts(session, firstArticle, false, oldReport))
            assertFalse(document.accepts(session, secondArticle, false, oldReport))
            assertFalse(document.accepts(session, secondArticle, false, null))
            assertTrue(document.accepts(session, secondArticle, false, newReport))
            assertTrue(document.accepts(session, secondArticle, false, newReport))
        }
    }

    @Test fun chapterNavigationKeepsTheCurrentLanguageDetection() {
        val document = JianTranslationDocument()
        val session = Any()
        val report = Any()

        assertTrue(document.accepts(session, "https://example.test/article#intro", false, report))
        assertTrue(document.accepts(session, "https://example.test/article#conclusion", false, report))
        assertTrue(document.accepts(session, "https://example.test/article", false, report))
    }
}
