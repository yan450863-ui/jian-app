package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.os.Bundle
import android.os.SystemClock
import java.util.UUID
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore

/** Main-thread only; the paired app renders these origins locally, never in model context. */
internal class InAgentConsent {
    private data class Offer(
        val uid: Int, val token: String, val control: Boolean, val expires: Long,
        val tabs: List<TabSessionState>,
    )
    private var pending: Offer? = null

    fun clear() { pending = null }

    fun offer(uid: Int, control: Boolean, store: BrowserStore): Bundle {
        val state = store.state
        if (!state.restoreComplete) return bridgeStatus("STARTING")
        val rows = state.tabs.asSequence()
            .filter { EcosystemPageRead.canRead(it) && (!control || canUseTaskTab(it.id, state.selectedTabId)) }
            .mapNotNull { tab -> readableOrigin(tab.content.url)?.takeIf { it.length <= 256 }?.let { tab to it } }
            .take(16).toList()
        if (rows.isEmpty()) {
            pending = null
            return bridgeStatus("NO_TABS")
        }
        val token = UUID.randomUUID().toString()
        val offer = Offer(uid, token, control, SystemClock.elapsedRealtime() + 60_000L, rows.map { it.first })
        pending = offer
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (pending === offer) pending = null }, 60_000L)
        return bridgeStatus("OK").apply {
            putString("offer", token)
            putStringArray("origins", rows.map { it.second }.toTypedArray())
        }
    }

    fun grant(uid: Int, token: String?, index: Int, store: BrowserStore, reader: EcosystemPageRead): Bundle {
        val offer = pending?.takeIf { it.uid == uid && it.token == token } ?: return bridgeStatus("STALE")
        pending = null
        if (SystemClock.elapsedRealtime() >= offer.expires) return bridgeStatus("STALE")
        val selected = offer.tabs.getOrNull(index) ?: return bridgeStatus("BAD_ARGS")
        val state = store.state
        val current = state.tabs.firstOrNull { it.id == selected.id } ?: return bridgeStatus("STALE")
        if (!EcosystemPageRead.canRead(current) || current.content.url != selected.content.url ||
            current.engineState.engineSession !== selected.engineState.engineSession ||
            (offer.control && !canUseTaskTab(current.id, state.selectedTabId))) return bridgeStatus("STALE")
        val grant = if (offer.control) reader.issueControl(uid, current, store) else reader.issue(uid, current)
        return if (grant == null) bridgeStatus("BUSY") else bridgeStatus("OK").apply { putString("grant", grant) }
    }
}
