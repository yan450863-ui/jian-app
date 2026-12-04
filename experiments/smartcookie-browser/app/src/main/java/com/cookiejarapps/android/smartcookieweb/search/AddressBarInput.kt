package com.cookiejarapps.android.smartcookieweb.search

import java.net.URI
import java.net.URISyntaxException
import mozilla.components.support.ktx.kotlin.isUrl

internal data class AddressBarInput(val text: String, val opensAddress: Boolean) {
    companion object {
        fun from(raw: String): AddressBarInput? {
            val trimmed = raw.trim().takeIf { it.isNotEmpty() } ?: return null
            val text = if (trimmed == "moz://a") "https://mozilla.org" else trimmed
            val qualified = qualifyHostAndPort(text)
            if (qualified != null && qualified.isUrl()) return AddressBarInput(qualified, true)
            return AddressBarInput(text, text.isUrl())
        }

        private fun qualifyHostAndPort(text: String): String? {
            val authority = text.takeWhile { it !in "/?#" }
            if (':' !in authority || authority.endsWith(':')) return null
            val address = try {
                URI("http://$authority").parseServerAuthority()
            } catch (_: URISyntaxException) {
                return null
            }
            val host = address.host ?: return null
            val isWebHost = '.' in host || ':' in host || host.equals("localhost", ignoreCase = true)
            if (!isWebHost || address.rawUserInfo != null || address.port !in 1..65535) return null
            return "http://$text"
        }
    }
}
