package com.cookiejarapps.android.smartcookieweb.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadFilenameFilterTest {
    @Test fun matchesEveryTermWithoutCaseOrOrderRequirements() {
        val names = listOf("Report-dec.PDF", "report-dec.zip", "notes.pdf", "Dec-REPORT.pdf")

        assertEquals(listOf(names[0], names[3]), names.filter(downloadFilenameFilter("pdf REPORT")))
    }

    @Test fun matchesChineseAndHandlesFullWidthSpaces() {
        val names = listOf("\u624B\u673A\u89C6\u9891.mp4", "\u624B\u673A\u56FE\u7247.png")

        assertEquals(listOf(names[0]), names.filter(downloadFilenameFilter(" \u624B\u673A\u3000mp4 ")))
    }

    @Test fun blankFilterKeepsTheListUnfiltered() {
        assertTrue(downloadFilenameFilter(" \t\u3000").invoke("anything.zip"))
    }
}
