package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.os.Bundle
import android.os.SystemClock
import java.util.UUID
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore

/** Main-thread only; the paired app renders these origins locally, never in model context. */
internal class InAgentConsent {
    private data class Offer(
        val uid: Int, val token: String, val control: Boolean, val expires: Long,
        val tabs: List<TabSessionState>, val selectedId: String?,
    )
    private var pending: Offer? = null
    private var handoffInProgress = false
    private var consentGeneration = 0L

    fun clear() {
        pending = null
        consentGeneration++
    }

    fun offer(uid: Int, control: Boolean, store: BrowserStore): Bundle {
        val state = store.state
        if (!state.restoreComplete) return bridgeStatus("STARTING")
        if (handoffInProgress) return bridgeStatus("BUSY")
        val rows = state.tabs.asSequence()
            .filter { EcosystemPageRead.canRead(it) && (!control || state.selectedTabId != null) }
            .mapNotNull { tab -> readableOrigin(tab.content.url)?.takeIf { it.length <= 256 }?.let { tab to it } }
            .take(16).toList()
        if (rows.isEmpty()) {
            pending = null
            return bridgeStatus("NO_TABS")
        }
        val token = UUID.randomUUID().toString()
        val offer = Offer(uid, token, control, SystemClock.elapsedRealtime() + 60_000L, rows.map { it.first }, state.selectedTabId)
        pending = offer
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (pending === offer) pending = null }, 60_000L)
        return bridgeStatus("OK").apply {
            putString("offer", token)
            putStringArray("origins", rows.map { it.second }.toTypedArray())
            putBooleanArray("handoffRequired", rows.map { control && it.first.id == state.selectedTabId }.toBooleanArray())
        }
    }

    suspend fun grant(
        uid: Int, token: String?, index: Int, store: BrowserStore, reader: EcosystemPageRead, enabled: () -> Boolean,
    ): Bundle {
        val offer = pending?.takeIf { it.uid == uid && it.token == token } ?: return bridgeStatus("STALE")
        pending = null
        if (SystemClock.elapsedRealtime() >= offer.expires) return bridgeStatus("STALE")
        val selected = offer.tabs.getOrNull(index) ?: return bridgeStatus("BAD_ARGS")
        fun verifiedTab(): TabSessionState? = store.state.tabs.firstOrNull { it.id == selected.id }
            ?.takeIf { EcosystemPageRead.canRead(it) && it.content.url == selected.content.url &&
                it.engineState.engineSession === selected.engineState.engineSession }
        val current = verifiedTab() ?: return bridgeStatus("STALE")
        if (!enabled()) return bridgeStatus("DISABLED")
        if (!offer.control) return grantReply(reader.issue(uid, current))
        if (handoffInProgress || reader.taskTab.value != null) return bridgeStatus("BUSY")
        when (existingTabGrantRoute(current.id, offer.selectedId, store.state.selectedTabId)) {
            ExistingTabGrantRoute.STALE -> return bridgeStatus("STALE")
            ExistingTabGrantRoute.GRANT_INACTIVE -> return grantReply(reader.issueControl(uid, current, store))
            ExistingTabGrantRoute.HANDOFF_SELECTED -> Unit
        }

        // No broad grant for the visible tab. After the user picks this exact document, place
        // a blank local home tab in front and grant only the original, now-inactive tab.
        handoffInProgress = true
        val generation = consentGeneration
        val home = createTab(url = "about:homepage")
        var granted = false
        try {
            store.dispatch(TabListAction.AddTabAction(home, select = true)).join()
            if (!enabled() || generation != consentGeneration) return bridgeStatus("DISABLED")
            if (SystemClock.elapsedRealtime() >= offer.expires || store.state.selectedTabId != home.id)
                return bridgeStatus("STALE")
            val inactive = verifiedTab() ?: return bridgeStatus("STALE")
            val grant = reader.issueControl(uid, inactive, store)
            granted = grant != null
            return grantReply(grant)
        } finally {
            handoffInProgress = false
            if (!granted) {
                // If the user already navigated the home tab, it is no longer ours to close.
                if (store.state.tabs.firstOrNull { it.id == home.id }?.content?.url == "about:homepage") {
                    store.dispatch(TabListAction.RemoveTabAction(home.id))
                }
            }
        }
    }

    private fun grantReply(grant: String?): Bundle =
        if (grant == null) bridgeStatus("BUSY") else bridgeStatus("OK").apply { putString("grant", grant) }
}
