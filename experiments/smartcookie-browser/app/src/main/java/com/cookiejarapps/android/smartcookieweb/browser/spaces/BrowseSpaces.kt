// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.spaces

import android.content.Context
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import com.cookiejarapps.android.smartcookieweb.ecosystem.BLANK_TASK_URL
import com.cookiejarapps.android.smartcookieweb.ecosystem.EcosystemPageRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.engine.EngineMiddleware
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.Settings
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.lib.state.Middleware
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebRequestError

/** One in-memory tab store per partition. Only the opaque persistent context IDs go to disk. */
internal class BrowseSpaces(
    context: Context,
    private val runtime: GeckoRuntime,
    private val engine: Engine,
    private val engineDefaults: Settings,
    private val scope: CoroutineScope,
    private val bridge: EcosystemPageRead,
) {
    private val ids = context.getSharedPreferences("jian_browse_spaces", Context.MODE_PRIVATE)
    private val groups = mutableMapOf<BrowseSpace, Group>()
    val ai get() = group(BrowseSpace.AI)

    fun group(space: BrowseSpace): Group {
        require(space != BrowseSpace.GENERAL)
        return groups.getOrPut(space) { Group(space) }
    }

    fun count(space: BrowseSpace): Int = groups[space]?.manualTabs?.size ?: 0

    inner class Group(val space: BrowseSpace) {
        private val temporary = space == BrowseSpace.TEMPORARY
        var contextId = if (temporary) space.newContext() else
            ids.getString(space.key, null)?.takeIf(space::owns) ?: space.prefix
            private set

        // The stock new-window delegate can create a session without a context. Route user
        // links to a checked tab in this group and never accept a window supplied by a page.
        private val isolatedEngine = object : Engine by engine {
            override fun createSession(private: Boolean, contextId: String?): EngineSession {
                require(private == temporary && space.owns(contextId))
                val raw = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(temporary).contextId(contextId).build())
                val isolated = GeckoEngineSession(runtime, temporary, engineDefaults, contextId, { raw })
                isolated.settings.historyTrackingDelegate = null
                val original = requireNotNull(raw.navigationDelegate)
                // Kotlin delegation skips Java interface default methods, including location changes.
                raw.navigationDelegate = object : NavigationDelegate {
                    override fun onLocationChange(session: GeckoSession, url: String?, permissions: List<ContentPermission>, hasUserGesture: Boolean) =
                        original.onLocationChange(session, url, permissions, hasUserGesture)

                    override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) = original.onCanGoBack(session, canGoBack)
                    override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) = original.onCanGoForward(session, canGoForward)
                    override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError) = original.onLoadError(session, uri, error)
                    override fun onSubframeLoadRequest(session: GeckoSession, request: LoadRequest) =
                        if (request.target == NavigationDelegate.TARGET_WINDOW_NEW) GeckoResult.deny()
                        else original.onSubframeLoadRequest(session, request)

                    override fun onLoadRequest(session: GeckoSession, request: LoadRequest): GeckoResult<AllowOrDeny>? {
                        if (request.target == NavigationDelegate.TARGET_WINDOW_NEW) {
                            val source = store.state.tabs.firstOrNull { it.engineState.engineSession === isolated }
                            if (request.hasUserGesture && source != null && source.id == store.state.selectedTabId &&
                                source.id != bridge.taskTab.value && JianWebAppUrl.browserUrl(request.uri)) add(request.uri)
                            return GeckoResult.deny()
                        }
                        if (request.uri != BLANK_TASK_URL && !JianWebAppUrl.browserUrl(request.uri)) return GeckoResult.deny()
                        return original.onLoadRequest(session, request)
                    }

                    override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? = null
                }
                return isolated
            }
        }

        private val isolate: Middleware<BrowserState, BrowserAction> = { current, next, action ->
            when (action) {
                is ContentAction.UpdatePermissionsRequest -> scope.launch { action.permissionRequest.reject() }
                is ContentAction.UpdateAppPermissionsRequest -> scope.launch { action.appPermissionRequest.reject() }
                is TabListAction.AddTabAction -> if (action.tab.contextId == contextId && action.tab.content.private == temporary) next(action) else Unit
                is EngineAction.LinkEngineSessionAction -> if (current.state.findTab(action.tabId)?.contextId == contextId) next(action)
                    else scope.launch { action.engineSession.close() }
                else -> next(action)
            }
        }
        val store: BrowserStore = BrowserStore(BrowserState(restoreComplete = true),
            listOf(bridge.protectTaskTab, isolate) + EngineMiddleware.create(isolatedEngine, scope, trimMemoryAutomatically = false))
        val actions = SessionUseCases(store)
        val taskId get() = bridge.taskTab.value?.takeIf { store.state.findTab(it) != null }
        val manualTabs get() = store.state.tabs.filter { it.id != bridge.taskTab.value && it.contextId == contextId }

        fun add(url: String = BLANK_TASK_URL) {
            require(url == BLANK_TASK_URL || JianWebAppUrl.browserUrl(url))
            val tab = createTab(url, private = temporary, contextId = contextId)
            store.dispatch(TabListAction.AddTabAction(tab, select = true))
        }

        fun select(id: String) {
            if (manualTabs.any { it.id == id }) store.dispatch(TabListAction.SelectTabAction(id))
        }

        fun close(id: String) {
            if (manualTabs.none { it.id == id }) return
            if (manualTabs.size == 1) add()
            store.dispatch(TabListAction.RemoveTabAction(id))
        }

        fun reset(): Boolean {
            if (taskId != null || bridge.temporaryTabId != null && bridge.taskStore(store) === store) return false
            val old = contextId
            val fresh = space.newContext()
            // Rotate before requesting asynchronous erasure, so new pages cannot see stale data.
            if (!temporary && !ids.edit().putString(space.key, fresh).commit()) return false
            contextId = fresh
            store.dispatch(TabListAction.RemoveTabsAction(store.state.tabs.map { it.id }))
            return runCatching { runtime.storageController.clearDataForSessionContext(old) }.isSuccess
        }
    }
}
