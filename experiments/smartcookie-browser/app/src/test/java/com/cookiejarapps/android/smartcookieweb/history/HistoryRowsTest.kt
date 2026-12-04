package com.cookiejarapps.android.smartcookieweb.history

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.concept.storage.VisitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryRowsTest {
    @Test fun groupsByLocalMidnightAndKeepsVisitOrder() {
        val now = ZonedDateTime.parse("2026-12-03T12:00:00+08:00[Asia/Shanghai]")
        val first = visit("2026-12-02T16:09:00Z")
        val second = visit("2026-12-02T16:00:00Z")
        val third = visit("2026-12-02T15:59:59Z")

        assertEquals(
            listOf(
                HistoryRow.Day(LocalDate.of(2026, 12, 3), HistoryRow.DayLabel.TODAY),
                HistoryRow.Entry(first, now.zone),
                HistoryRow.Entry(second, now.zone),
                HistoryRow.Day(LocalDate.of(2026, 12, 2), HistoryRow.DayLabel.YESTERDAY),
                HistoryRow.Entry(third, now.zone),
            ),
            buildHistoryRows(listOf(first, second, third), HistorySearchQuery(""), now),
        )
    }

    @Test fun yesterdayIsThePreviousCalendarDateAcrossDaylightSaving() {
        val now = ZonedDateTime.parse("2026-03-09T00:15:00-04:00[America/New_York]")
        val visits = listOf(visit("2026-03-09T03:50:00Z"), visit("2026-03-08T04:55:00Z"))

        assertEquals(
            listOf(
                HistoryRow.Day(LocalDate.of(2026, 3, 8), HistoryRow.DayLabel.YESTERDAY),
                HistoryRow.Day(LocalDate.of(2026, 3, 7), HistoryRow.DayLabel.DATE),
            ),
            buildHistoryRows(visits, HistorySearchQuery(""), now).filterIsInstance<HistoryRow.Day>(),
        )
    }

    @Test fun searchChecksTitlesAndAddressesWithoutEmptyHeadings() {
        val now = ZonedDateTime.parse("2026-12-03T12:00:00Z")
        val titleMatch = visit("2026-12-03T11:00:00Z", title = "Travel Guide")
        val unrelated = visit("2026-12-02T11:00:00Z", title = "News")
        val urlMatch = visit("2026-12-01T11:00:00Z", url = "https://example.test/guide")
        val visits = listOf(titleMatch, unrelated, urlMatch)

        assertEquals(
            listOf(
                HistoryRow.Day(LocalDate.of(2026, 12, 3), HistoryRow.DayLabel.TODAY),
                HistoryRow.Entry(titleMatch, now.zone),
                HistoryRow.Day(LocalDate.of(2026, 12, 1), HistoryRow.DayLabel.DATE),
                HistoryRow.Entry(urlMatch, now.zone),
            ),
            buildHistoryRows(visits, HistorySearchQuery("GUIDE"), now),
        )
        assertTrue(buildHistoryRows(visits, HistorySearchQuery("missing"), now).isEmpty())
    }

    @Test fun searchCanCombineWordsFromTheTitleAndAddress() {
        val now = ZonedDateTime.parse("2026-12-03T12:00:00Z")
        val match = visit("2026-12-03T11:00:00Z", "Travel Guide", "https://docs.example.test/one")
        val wrongSite = visit("2026-12-03T10:00:00Z", "Travel Guide", "https://news.example.test/two")
        val wrongTitle = visit("2026-12-02T11:00:00Z", "Travel News", "https://docs.example.test/three")
        val visits = listOf(match, wrongSite, wrongTitle)
        val results = buildHistoryRows(visits, HistorySearchQuery(" DOCS.example.test\u3000guide "), now)

        assertEquals(listOf(HistoryRow.Entry(match, now.zone)), results.filterIsInstance<HistoryRow.Entry>())
        val blank = HistorySearchQuery(" \t\u3000")
        assertTrue(blank.isEmpty)
        assertTrue(visits.all(blank::matches))
    }

    private fun visit(time: String, title: String? = null, url: String = "https://example.test/") =
        VisitInfo(url, title, Instant.parse(time).toEpochMilli(), VisitType.LINK, null, false)
}
