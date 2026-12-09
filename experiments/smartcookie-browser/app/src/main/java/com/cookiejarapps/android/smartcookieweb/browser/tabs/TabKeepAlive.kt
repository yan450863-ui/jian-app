package com.cookiejarapps.android.smartcookieweb.browser.tabs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.RestoreCompleteAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

internal class TabKeepAlive(
    private val read: () -> Set<String> = { emptySet() },
    private val write: (Set<String>) -> Unit = {},
) : Middleware<BrowserState, BrowserAction> {
    private val protectedIds = MutableStateFlow<Set<String>>(emptySet())
    val changes = protectedIds.asStateFlow()
    val ids: Set<String> get() = protectedIds.value

    fun replace(store: Store<BrowserState, BrowserAction>, selection: Set<String>): Boolean = synchronized(store) {
        if (!store.state.restoreComplete) return@synchronized false
        val selected = choices(store.state.tabs).mapNotNullTo(mutableSetOf()) { tab -> tab.id.takeIf(selection::contains) }
        update(selected)
    }

    fun setProtected(store: Store<BrowserState, BrowserAction>, id: String, enabled: Boolean): Boolean = synchronized(store) {
        val state = store.state
        if (!state.restoreComplete) return@synchronized false
        val tab = state.tabs.firstOrNull { it.id == id } ?: return@synchronized false
        if (!canChoose(tab)) return@synchronized false
        update(if (enabled) ids + id else ids - id)
    }

    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        if (action == RestoreCompleteAction && !store.state.restoreComplete) {
            val saved = read()
            val restored = retainOpenTabs(store.state.tabs, saved)
            protectedIds.value = restored
            if (restored != saved) write(restored)
        }
        next(action)
        when (action) {
            is TabListAction.RemoveTabAction, is TabListAction.RemoveTabsAction,
            is TabListAction.RemoveAllTabsAction, TabListAction.RemoveAllNormalTabsAction ->
                synchronized(store) {
                    if (ids.isNotEmpty()) update(retainOpenTabs(store.state.tabs, ids))
                }
            else -> Unit
        }
    }

    fun hasChoices(tabs: List<TabSessionState>): Boolean = tabs.any(::canChoose)

    fun choices(tabs: List<TabSessionState>): List<TabSessionState> = tabs.filter(::canChoose)

    private fun update(selection: Set<String>): Boolean {
        if (ids == selection) return false
        write(selection)
        protectedIds.value = selection
        return true
    }

    private fun retainOpenTabs(tabs: List<TabSessionState>, selection: Set<String>): Set<String> =
        tabs.mapNotNullTo(mutableSetOf()) { tab -> tab.id.takeIf { isOrdinary(tab) && it in selection } }

    fun canChoose(tab: TabSessionState): Boolean =
        isOrdinary(tab) && (tab.id in ids || TabSleepPolicy.isWebPage(tab.content.url))

    private fun isOrdinary(tab: TabSessionState): Boolean = !tab.content.private && tab.contextId == null
}
