// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import mozilla.components.browser.engine.gecko.GeckoEngineSessionState
import mozilla.components.browser.session.storage.RecoverableBrowserState
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.recover.RecoverableTab

internal fun BrowserState.tabForRestore() = selectedTab
    ?: tabs.lastOrNull { !it.content.private }
    ?: tabs.lastOrNull()

internal fun BrowserState.forSessionSnapshot(excludeTabId: String? = null): BrowserState {
    val normal = tabs.filterNot { it.content.private || it.id == excludeTabId }
    val selection = selectedTab?.takeIf { it in normal }
        ?: normal.maxByOrNull { it.lastAccess }
    return copy(tabs = normal, selectedTabId = selection?.id)
}

internal fun RecoverableBrowserState.withCurrentPageSnapshots(): RecoverableBrowserState = copy(
    tabs = tabs.map { it.withCurrentPageSnapshot() },
)

internal fun snapshotMatchesCurrentPage(snapshotUrl: String?, pageUrl: String): Boolean =
    snapshotUrl == pageUrl

internal fun RecoverableTab.withCurrentPageSnapshot(): RecoverableTab {
    val snapshot = engineSessionState as? GeckoEngineSessionState ?: return this
    val url = state.url
    if (state.readerState.active ||
        !(url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true))
    ) {
        return this
    }
    val history = snapshot.readHistory()
    return if (history != null &&
        !snapshotMatchesCurrentPage(history.getOrNull(history.currentIndex)?.uri, url)
    ) {
        copy(engineSessionState = null)
    } else {
        this
    }
}
