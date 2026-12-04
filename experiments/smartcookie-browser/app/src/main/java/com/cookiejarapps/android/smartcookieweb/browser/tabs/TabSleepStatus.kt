package com.cookiejarapps.android.smartcookieweb.browser.tabs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.EngineSessionState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

internal class TabSleepStatus : Middleware<BrowserState, BrowserAction> {
    private val suspended = MutableStateFlow<Set<String>>(emptySet())
    val ids = suspended.asStateFlow()

    fun recordSuspended(tab: TabSessionState?, snapshot: EngineSessionState): Boolean {
        if (tab == null || !tab.canResumeSnapshot() || tab.engineState.engineSessionState !== snapshot) return false
        suspended.value = suspended.value + tab.id
        return true
    }

    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        next(action)
        val marked = suspended.value
        if (marked.isEmpty()) return
        when (action) {
            is EngineAction.LinkEngineSessionAction -> if (action.tabId in marked) suspended.value = marked - action.tabId
            is EngineAction.KillEngineSessionAction -> if (action.tabId in marked) suspended.value = marked - action.tabId
            EngineAction.PurgeHistoryAction, is TabListAction.RemoveTabAction, is TabListAction.RemoveTabsAction,
            is TabListAction.RemoveAllTabsAction, TabListAction.RemoveAllNormalTabsAction -> {
                suspended.value = store.state.tabs.mapNotNullTo(mutableSetOf()) { tab ->
                    tab.id.takeIf { it in marked && tab.canResumeSnapshot() }
                }
            }
            else -> Unit
        }
    }

    private fun TabSessionState.canResumeSnapshot(): Boolean = !content.private && !engineState.crashed &&
        engineState.engineSession == null && engineState.engineSessionState != null
}
