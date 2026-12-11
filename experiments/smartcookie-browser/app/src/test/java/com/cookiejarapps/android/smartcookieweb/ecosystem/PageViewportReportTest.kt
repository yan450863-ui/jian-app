package com.cookiejarapps.android.smartcookieweb.ecosystem

import org.junit.Assert.*
import org.junit.Test

class PageViewportReportTest {
    private val scroll = mapOf<String, Any?>("viewportWidth" to 375, "viewportHeight" to 720,
        "beforeX" to 0, "beforeY" to 0, "afterX" to 0, "afterY" to 500,
        "maxX" to 0, "maxY" to 1000, "scrollState" to "moved")

    @Test fun viewportDoesNotInventMissingOrInvalidNumbers() {
        val valid = mapOf<String, Any?>("viewportWidth" to 375, "viewportHeight" to 720,
            "scrollX" to 0, "scrollY" to 100, "scrollMaxX" to 0, "scrollMaxY" to 1000)
        assertTrue(PageViewportReport.parse(valid)!!.available)
        assertFalse(PageViewportReport.parse(valid + ("viewportWidth" to 0))!!.available)
        assertNull(PageViewportReport.parse(valid - "scrollY"))
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1, "100")) {
            assertNull(PageViewportReport.parse(valid + ("scrollY" to invalid)))
        }
    }

    @Test fun scrollStateComesFromObservedMovementAndDirection() {
        assertEquals("moved", PageScrollReport.parse(scroll, 500)!!.state)
        val still = scroll + ("afterY" to 0)
        assertEquals("no_movement", PageScrollReport.parse(still, 500)!!.state)
        assertEquals("at_boundary", PageScrollReport.parse(still, -500)!!.state)
        assertEquals("at_boundary", PageScrollReport.parse(scroll + mapOf("beforeY" to 1000, "afterY" to 1000), 500)!!.state)
        assertEquals("no_movement", PageScrollReport.parse(scroll, -500)!!.state)
    }

    @Test fun completeReportsRequireFiniteRealPositionsAndViewport() {
        assertNull(PageScrollReport.parse(scroll - "afterY", 500))
        assertNull(PageScrollReport.parse(scroll + ("viewportHeight" to 0), 500))
        assertNull(PageScrollReport.parse(scroll + ("afterY" to Double.NaN), 500))
        assertNull(PageScrollReport.parse(scroll + ("scrollState" to "made_up"), 500))
    }

    @Test fun unavailableReportsPreserveOnlyActualPartialObservations() {
        val data = mapOf<String, Any?>("scrollState" to "viewport_unavailable", "viewportWidth" to 0,
            "viewportHeight" to Double.NaN)
        val report = PageScrollReport.parse(data, 500)!!
        assertEquals("viewport_unavailable", report.state)
        assertEquals(mapOf("viewportWidth" to 0.0), report.values)
        assertEquals(emptyMap<String, Double>(), PageScrollReport.parse(mapOf("scrollState" to "document_not_ready"), 1)!!.values)
    }
}
