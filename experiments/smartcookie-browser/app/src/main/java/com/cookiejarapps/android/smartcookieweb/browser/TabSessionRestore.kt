// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState

internal fun BrowserState.tabForRestore() = selectedTab
    ?: tabs.lastOrNull { !it.content.private }
    ?: tabs.lastOrNull()

internal fun BrowserState.forSessionSnapshot(): BrowserState =
    if (selectedTab?.content?.private == true) copy(selectedTabId = null) else this
