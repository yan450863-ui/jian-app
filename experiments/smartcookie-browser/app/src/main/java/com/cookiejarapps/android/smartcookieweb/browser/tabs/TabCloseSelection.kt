package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.TabSessionState

internal class TabCloseSelection(
    tabs: List<TabSessionState>,
    private val privateGroup: Boolean,
    taskTabId: String?,
) {
    val candidates = tabs.filter { it.content.private == privateGroup && it.id != taskTabId }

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
