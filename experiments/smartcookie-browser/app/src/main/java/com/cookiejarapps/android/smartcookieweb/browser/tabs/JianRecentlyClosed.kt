package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.net.Uri
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.recover.RecoverableTab
import mozilla.components.browser.state.state.recover.toRecoverableTab

internal class JianRecentlyClosed {
    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun remember(closed: List<TabSessionState>): List<RecoverableTab> {
        val time = System.currentTimeMillis()
        val newEntries = closed.asSequence()
            .filter { !it.content.private && Uri.parse(it.content.url).scheme in WEB_SCHEMES }
            .take(MAX_ENTRIES)
            .map { Entry(it.toRecoverableTab(), time) }
            .toList()
        val newIds = newEntries.mapTo(hashSetOf()) { it.tab.state.id }
        entries.removeAll { it.tab.state.id in newIds }
        entries.addAll(0, newEntries)
        if (entries.size > MAX_ENTRIES) entries.subList(MAX_ENTRIES, entries.size).clear()
        return newEntries.map { it.tab }
    }

    @Synchronized
    fun snapshot(): List<RecoverableTab> = entries.map { it.tab }

    @Synchronized
    fun contains(tab: RecoverableTab): Boolean = entries.any { it.tab === tab }

    @Synchronized
    fun remove(tab: RecoverableTab) {
        entries.removeAll { it.tab === tab }
    }

    @Synchronized
    fun clearSince(time: Long) {
        entries.removeAll { it.closedAt >= time }
    }

    private data class Entry(val tab: RecoverableTab, val closedAt: Long)

    private companion object {
        const val MAX_ENTRIES = 20
        val WEB_SCHEMES = setOf("http", "https")
    }
}
