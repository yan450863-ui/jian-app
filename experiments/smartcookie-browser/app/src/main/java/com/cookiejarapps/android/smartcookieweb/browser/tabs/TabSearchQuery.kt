// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

internal class TabSearchQuery(raw: String) {
    private val terms = raw.split(Whitespace).filter { it.isNotEmpty() }

    fun matches(title: String, url: String): Boolean = terms.all { term ->
        title.contains(term, ignoreCase = true) || url.contains(term, ignoreCase = true)
    }

    private companion object {
        val Whitespace = Regex("[\\s\\p{Z}]+")
    }
}
