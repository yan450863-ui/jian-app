package com.cookiejarapps.android.smartcookieweb.browser.tabs

import java.net.URI
import java.net.URISyntaxException
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.recover.RecoverableTab

internal fun tabSiteLabels(visibleTabs: List<TabSessionState>): Map<String, String> =
    siteLabels(visibleTabs, { it.id }, { it.content.title }, { it.content.url })

internal fun recentlyClosedSiteLabels(tabs: List<RecoverableTab>): Map<String, String> =
    siteLabels(tabs, { it.state.id }, { it.state.title }, { it.state.url })

private fun <Tab> siteLabels(
    tabs: List<Tab>,
    id: (Tab) -> String,
    title: (Tab) -> String,
    url: (Tab) -> String,
): Map<String, String> = buildMap {
    val byTitle = tabs.filter { title(it).isNotBlank() }.groupBy { title(it).trim().lowercase() }
    for (group in byTitle.values) {
        if (group.size < 2) continue
        val sites = group.mapNotNull { tab -> tabHost(url(tab))?.let { id(tab) to it } }
        if (sites.map { it.second }.distinct().size > 1) putAll(sites)
    }
}

private fun tabHost(url: String): String? {
    val address = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return null
    }
    if (!address.scheme.equals("http", ignoreCase = true) && !address.scheme.equals("https", ignoreCase = true)) return null
    return address.host?.lowercase()
}
