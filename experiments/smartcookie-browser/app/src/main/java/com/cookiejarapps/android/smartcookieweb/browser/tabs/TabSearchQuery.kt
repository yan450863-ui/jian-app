// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.TabSessionState

internal class TabSearchQuery(raw: String) {
    private val terms = raw.split(Whitespace).filter { it.isNotEmpty() }

    fun matches(title: String, url: String): Boolean = terms.all { term ->
        title.contains(term, ignoreCase = true) || url.contains(term, ignoreCase = true)
    }

    fun matches(tab: TabSessionState, homeTitle: String): Boolean {
        val title = if (tab.content.url == "about:homepage") homeTitle else tab.content.title
        return matches(title, tab.content.url)
    }

    fun confirmedSingleResult(
        shown: TabSessionState?, liveTabs: List<TabSessionState>, privateGroup: Boolean, homeTitle: String,
    ): TabSessionState? {
        if (shown == null || terms.isEmpty()) return null
        return liveTabs.singleOrNull { it.content.private == privateGroup && matches(it, homeTitle) }
            ?.takeIf { it.id == shown.id && it.content.url == shown.content.url }
    }

    private companion object {
        val Whitespace = Regex("[\\s\\p{Z}]+")
    }
}
