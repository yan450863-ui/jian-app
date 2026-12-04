package com.cookiejarapps.android.smartcookieweb.offline

import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import mozilla.components.browser.state.state.TabSessionState

internal fun TabSessionState.offlineCopySource(): String? {
    if (content.private || content.loading || contextId != null) return null
    val url = if (readerState.active) readerState.activeUrl ?: return null else content.url
    return url.takeIf { it == content.url && it.length in 1..4096 && JianWebAppUrl.browserUrl(it) }
}
