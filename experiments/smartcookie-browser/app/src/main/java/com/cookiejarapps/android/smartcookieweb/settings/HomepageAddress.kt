// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.settings

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Accept a web address, never interpret a mistyped preference as a search. */
internal fun websiteAddress(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty() || text.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val explicit = text.startsWith("https://", true) || text.startsWith("http://", true)
    val authority = (if (explicit) text.substringAfter("://") else text).takeWhile { it !in "/?#" }
    if (authority.isBlank() || '@' in authority || authority.endsWith(':')) return null
    val url = (if (explicit) text else "https://$text").toHttpUrlOrNull() ?: return null
    val host = url.host
    if (!explicit && '.' !in host && ':' !in host && host != "localhost") return null
    if (host.startsWith('.') || ".." in host || host.contains('%')) return null
    return url.toString()
}

internal fun newTabAddress(type: Int, custom: String): String = when (type) {
    HomepageChoice.BLANK_PAGE.ordinal -> "about:blank"
    HomepageChoice.CUSTOM_PAGE.ordinal -> websiteAddress(custom) ?: "about:homepage"
    else -> "about:homepage"
}
