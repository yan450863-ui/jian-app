package com.cookiejarapps.android.smartcookieweb.components.toolbar

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.util.Locale

internal object JianCleanLink {
    private val trackingKeys = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_id", "utm_term", "utm_content",
        "fbclid", "gclid", "dclid", "msclkid", "ttclid",
    )
    private val accessKeys = setOf(
        "signature", "sig", "sign", "token", "access_token", "auth", "auth_token", "key", "api_key",
        "x-amz-signature", "x-goog-signature", "x-oss-signature", "key-pair-id",
    )

    fun withoutTracking(url: String): String? {
        val parsed = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        if ((scheme != "http" && scheme != "https") || parsed.host.isNullOrEmpty() || parsed.rawUserInfo != null) return null

        val query = parsed.rawQuery ?: return null
        if (';' in query) return null
        val kept = mutableListOf<String>()
        var changed = false
        for (part in query.split('&')) {
            val name = URLDecoder.decode(part.substringBefore('='), Charsets.UTF_8.name()).lowercase(Locale.ROOT)
            when (name) {
                in accessKeys -> return null
                in trackingKeys -> changed = true
                else -> kept += part
            }
        }
        if (!changed) return null
        val base = url.substringBefore('?')
        val remaining = if (kept.any(String::isNotEmpty)) "?${kept.joinToString("&")}" else ""
        val fragment = parsed.rawFragment?.let { "#$it" }.orEmpty()
        return base + remaining + fragment
    }
}
