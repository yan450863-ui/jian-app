package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.TabSessionState

internal class TabCloseSelection(
    tabs: List<TabSessionState>,
    private val privateGroup: Boolean,
    taskTabId: String?,
    keepOpenIds: Set<String> = emptySet(),
) {
    val candidates = tabs.filter { it.content.private == privateGroup && it.id != taskTabId && it.id !in keepOpenIds }

    fun resolve(selectedIds: Set<String>, liveTabs: List<TabSessionState>, taskTabId: String?): List<String>? {
        if (selectedIds.isEmpty()) return null
        val selected = candidates.filter { it.id in selectedIds }
        if (selected.size != selectedIds.size) return null
        val liveById = liveTabs.associateBy { it.id }
        return selected.map { tab ->
            val live = liveById[tab.id] ?: return null
            if (live.content.private != privateGroup || live.id == taskTabId || live.content.url != tab.content.url) {
                return null
            }
            live.id
        }
    }

    fun bulkIds(keepId: String?): Set<String> = candidates.mapNotNullTo(mutableSetOf()) { tab ->
        tab.id.takeUnless { it == keepId }
    }

    fun resolveBulk(liveTabs: List<TabSessionState>, taskTabId: String?, keepOpenIds: Set<String>, keepId: String?): List<String>? {
        val ids = bulkIds(keepId)
        val live = TabCloseSelection(liveTabs, privateGroup, taskTabId, keepOpenIds)
        if (live.bulkIds(keepId) != ids) return null
        return resolve(ids, liveTabs, taskTabId)
    }
}

internal fun tabAfterClosingSelection(
    tabs: List<TabSessionState>,
    selected: TabSessionState,
    closingIds: Set<String>,
): String? {
    val selectedPosition = tabs.indexOfFirst { it.id == selected.id }
    fun isSameGroupSurvivor(tab: TabSessionState) =
        tab.content.private == selected.content.private && tab.id !in closingIds

    if (selectedPosition >= 0) {
        val next = tabs.subList(selectedPosition + 1, tabs.size).firstOrNull(::isSameGroupSurvivor)
        val adjacent = next ?: tabs.subList(0, selectedPosition).lastOrNull(::isSameGroupSurvivor)
        if (adjacent != null) return adjacent.id
    }
    return tabs.lastOrNull { !it.content.private && it.id !in closingIds }?.id
}
