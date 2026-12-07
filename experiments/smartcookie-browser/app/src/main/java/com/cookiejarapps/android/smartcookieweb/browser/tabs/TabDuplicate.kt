package com.cookiejarapps.android.smartcookieweb.browser.tabs

import com.cookiejarapps.android.smartcookieweb.browser.readHistory
import java.net.URI
import java.net.URISyntaxException
import mozilla.components.browser.engine.gecko.GeckoEngineSessionState
import mozilla.components.browser.state.state.TabSessionState

internal fun TabSessionState.canDuplicateTab(taskTabId: String?): Boolean {
    if (id == taskTabId || contextId != null) return false
    val address = try {
        URI(content.url)
    } catch (_: URISyntaxException) {
        return false
    }
    return (address.scheme.equals("http", ignoreCase = true) || address.scheme.equals("https", ignoreCase = true)) &&
        !address.host.isNullOrEmpty() && address.rawUserInfo == null
}

internal fun TabSessionState.matchesDuplicateSource(source: TabSessionState): Boolean =
    id == source.id && content.url == source.content.url && content.private == source.content.private &&
        contextId == source.contextId

internal fun TabSessionState.matchesDuplicateHistory(address: String?, index: Int, count: Int): Boolean =
    canReuseDuplicateHistory() && index in 0 until count &&
        address == content.url && (index > 0) == content.canGoBack && (index < count - 1) == content.canGoForward

internal fun TabSessionState.canReuseDuplicateHistory(): Boolean =
    !content.loading && !content.hasFormData && !engineState.crashed && !readerState.active

internal fun TabSessionState.duplicateSnapshot(): GeckoEngineSessionState? {
    if (!canReuseDuplicateHistory()) return null
    val snapshot = engineState.engineSessionState as? GeckoEngineSessionState ?: return null
    val history = snapshot.readHistory() ?: return null
    val index = history.currentIndex
    return snapshot.takeIf { matchesDuplicateHistory(history.getOrNull(index)?.uri, index, history.size) }
}
