// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import mozilla.components.browser.engine.gecko.GeckoEngineSessionState
import mozilla.components.browser.session.storage.RecoverableBrowserState
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState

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
    tabs = tabs.map { tab ->
        val snapshot = tab.engineSessionState as? GeckoEngineSessionState
        val url = tab.state.url
        if (snapshot == null || tab.state.readerState.active ||
            !(url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true))
        ) {
            tab
        } else {
            val history = snapshot.readHistory()
            if (history != null && history.getOrNull(history.currentIndex)?.uri != url) {
                tab.copy(engineSessionState = null)
            } else {
                tab
            }
        }
    },
)
