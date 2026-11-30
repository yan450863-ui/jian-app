// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.manifest.WebAppManifest
import mozilla.components.feature.pwa.ext.installableManifest
import java.net.URI
import java.util.Locale

internal object JianWebAppUrl {
    private val encodedPathSeparator = Regex("%(?:2e|2f|5c)", RegexOption.IGNORE_CASE)
    fun installable(tab: TabSessionState): WebAppManifest? {
        if (tab.content.private || tab.content.loading || tab.readerState.active) return null
        val manifest = tab.installableManifest() ?: return null
        return manifest.takeIf { accepts(it, tab.content.url) }
    }

    fun accepts(manifest: WebAppManifest, page: String): Boolean {
        if (manifest.display == WebAppManifest.DisplayMode.BROWSER) return false
        val start = https(manifest.startUrl) ?: return false
        val scope = manifest.scope?.let { https(it) ?: return false } ?: start.resolve(".")
        val target = https(page) ?: return false
        return sameOrigin(start, scope) && sameOrigin(start, target) &&
            within(scope, start) && within(scope, target)
    }

    fun browserUrl(url: String): Boolean = parse(url) != null

    private fun within(scope: URI, target: URI): Boolean {
        val prefix = scope.rawPath.ifEmpty { "/" }
        val path = target.rawPath.ifEmpty { "/" }
        if (encodedPathSeparator.containsMatchIn(prefix) || encodedPathSeparator.containsMatchIn(path)) return false
        return path == prefix || path.startsWith(if (prefix.endsWith('/')) prefix else "$prefix/")
    }

    private fun sameOrigin(first: URI, second: URI): Boolean =
        first.host.equals(second.host, ignoreCase = true) && port(first) == port(second)

    private fun port(uri: URI) = if (uri.port == -1) 443 else uri.port

    private fun https(value: String): URI? = parse(value)?.takeIf { it.scheme.equals("https", true) }

    private fun parse(value: String): URI? {
        val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http") || uri.host.isNullOrEmpty() ||
            uri.rawUserInfo != null || uri.port > 65535) return null
        return uri.normalize()
    }
}
