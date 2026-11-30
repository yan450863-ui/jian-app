// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.action.DefaultDesktopModeAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.EngineSession
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal class JianSiteMode(context: Context) {
    enum class Choice { DEFAULT, MOBILE, DESKTOP }

    private val preferences = context.getSharedPreferences("jian_site_display", Context.MODE_PRIVATE)
    private val privateChoices = ConcurrentHashMap<String, Pair<String, Choice>>()

    var defaultDesktop: Boolean
        get() = preferences.getBoolean("default_desktop", false)
        set(value) { preferences.edit().putBoolean("default_desktop", value).apply() }

    fun choice(tab: TabSessionState, host: String): Choice {
        if (tab.content.private) {
            return privateChoices[tab.id]?.takeIf { it.first == host }?.second ?: Choice.DEFAULT
        }
        return when (preferences.getString("host:$host", null)) {
            "mobile" -> Choice.MOBILE
            "desktop" -> Choice.DESKTOP
            else -> Choice.DEFAULT
        }
    }

    fun select(tab: TabSessionState, host: String, choice: Choice) {
        if (tab.content.private) {
            if (choice == Choice.DEFAULT) privateChoices.remove(tab.id)
            else privateChoices[tab.id] = host to choice
        } else {
            preferences.edit().apply {
                when (choice) {
                    Choice.DEFAULT -> remove("host:$host")
                    Choice.MOBILE -> putString("host:$host", "mobile")
                    Choice.DESKTOP -> putString("host:$host", "desktop")
                }
            }.apply()
        }
    }

    fun desired(tab: TabSessionState, host: String): Boolean = when (choice(tab, host)) {
        Choice.DEFAULT -> defaultDesktop
        Choice.MOBILE -> false
        Choice.DESKTOP -> true
    }

    fun beforeWebNavigation(tab: TabSessionState, url: String, engine: EngineSession) {
        host(url)?.let { engine.toggleDesktopMode(desired(tab, it), reload = false) }
    }

    fun middleware(engineScope: CoroutineScope) = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(
            store: Store<BrowserState, BrowserAction>,
            next: (BrowserAction) -> Unit,
            action: BrowserAction,
        ) {
            when (action) {
                is EngineAction.CreateEngineSessionAction -> {
                    val tab = store.state.findTab(action.tabId)
                    if (tab != null && tab.engineState.engineSession == null) {
                        host(tab.content.url)?.let { host ->
                            val desktop = desired(tab, host)
                            if (tab.content.desktopMode != desktop) {
                                // Gecko's creation middleware reads this value before restoring the session.
                                next(ContentAction.UpdateTabDesktopMode(tab.id, desktop))
                            }
                        }
                    }
                }
                is EngineAction.LoadUrlAction -> {
                    // Queue before the matching engine action on the same dispatcher; keep its flags and referrer.
                    engineScope.launch {
                        val tab = store.state.findTab(action.tabId) ?: return@launch
                        val engine = tab.engineState.engineSession ?: return@launch
                        beforeWebNavigation(tab, action.url, engine)
                    }
                }
                is EngineAction.ReloadAction -> engineScope.launch {
                    val tab = store.state.findTab(action.tabId) ?: return@launch
                    val engine = tab.engineState.engineSession ?: return@launch
                    beforeWebNavigation(tab, tab.content.url, engine)
                }.let { Unit }
                else -> Unit
            }
            next(action)
            if (action is TabListAction && privateChoices.isNotEmpty()) {
                val live = store.state.tabs.asSequence().filter { it.content.private }.map { it.id }.toSet()
                privateChoices.keys.retainAll(live)
            }
        }
    }

    fun setDefault(store: Store<BrowserState, BrowserAction>, enabled: Boolean) {
        defaultDesktop = enabled
        store.dispatch(DefaultDesktopModeAction.DesktopModeUpdated(enabled))
    }

    companion object {
        fun host(url: String): String? {
            val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
            if (!"https".equals(uri.scheme, ignoreCase = true) &&
                !"http".equals(uri.scheme, ignoreCase = true)) return null
            return uri.host?.trimEnd('.')?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        }
    }
}
