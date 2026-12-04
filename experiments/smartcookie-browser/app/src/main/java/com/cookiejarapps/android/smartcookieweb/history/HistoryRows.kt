package com.cookiejarapps.android.smartcookieweb.history

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import mozilla.components.concept.storage.VisitInfo

internal sealed interface HistoryRow {
    data class Day(val date: LocalDate, val label: DayLabel) : HistoryRow
    data class Entry(val visit: VisitInfo, val zone: ZoneId) : HistoryRow

    enum class DayLabel { TODAY, YESTERDAY, DATE }
}

internal class HistorySearchQuery(val text: String) {
    private val terms = text.split(Whitespace).filter(String::isNotEmpty)
    val isEmpty get() = terms.isEmpty()

    fun matches(visit: VisitInfo): Boolean = terms.all { term ->
        visit.title?.contains(term, ignoreCase = true) == true || visit.url.contains(term, ignoreCase = true)
    }

    private companion object {
        val Whitespace = Regex("[\\s\\p{Z}]+")
    }
}

internal fun buildHistoryRows(visits: List<VisitInfo>, filter: HistorySearchQuery, now: ZonedDateTime): List<HistoryRow> {
    val today = now.toLocalDate()
    val yesterday = today.minusDays(1)
    var previousDay: LocalDate? = null
    return buildList {
        for (visit in visits) {
            if (!filter.matches(visit)) continue

            val day = Instant.ofEpochMilli(visit.visitTime).atZone(now.zone).toLocalDate()
            if (day != previousDay) {
                val label = when (day) {
                    today -> HistoryRow.DayLabel.TODAY
                    yesterday -> HistoryRow.DayLabel.YESTERDAY
                    else -> HistoryRow.DayLabel.DATE
                }
                add(HistoryRow.Day(day, label))
                previousDay = day
            }
            add(HistoryRow.Entry(visit, now.zone))
        }
    }
}
