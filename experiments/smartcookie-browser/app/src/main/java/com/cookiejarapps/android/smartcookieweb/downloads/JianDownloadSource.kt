package com.cookiejarapps.android.smartcookieweb.downloads

import java.net.URI
import java.net.URISyntaxException
import mozilla.components.browser.state.state.content.DownloadState

internal fun downloadSourceHost(url: String): String? {
    val address = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return null
    }
    val defaultPort = when {
        address.scheme.equals("https", ignoreCase = true) -> 443
        address.scheme.equals("http", ignoreCase = true) -> 80
        else -> return null
    }
    val host = address.host ?: return null
    return when (val port = address.port) {
        -1, defaultPort -> host
        in 1..65535 -> "$host:$port"
        else -> null
    }
}

internal fun duplicateDownloadSources(downloads: List<DownloadState>): Map<String, String> = buildMap {
    val byName = downloads.groupBy { it.private to it.fileName.orEmpty().trim().lowercase() }
    for (group in byName.values) {
        if (group.size < 2) continue
        val sources = group.mapNotNull { task -> downloadSourceHost(task.url)?.let { task.id to it } }
        if (sources.map { it.second.lowercase() }.distinct().size > 1) putAll(sources)
    }
}
