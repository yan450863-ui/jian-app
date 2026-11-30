// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.ssl

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

internal data class SiteConnection(val host: String?, val status: Status) {
    enum class Status { VERIFIED, UNENCRYPTED, UNVERIFIED, UNKNOWN, NOT_APPLICABLE }

    companion object {
        fun forPage(url: String, reportedHost: String, secure: Boolean?, loading: Boolean): SiteConnection {
            val uri = try { URI(url) } catch (_: URISyntaxException) { return SiteConnection(null, Status.UNKNOWN) }
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return SiteConnection(null, Status.NOT_APPLICABLE)
            val host = uri.host ?: return SiteConnection(null, Status.UNKNOWN)
            return when {
                scheme == "http" -> SiteConnection(host, Status.UNENCRYPTED)
                loading || secure == null || canonicalHost(reportedHost) != canonicalHost(host) ->
                    SiteConnection(host, Status.UNKNOWN)
                secure -> SiteConnection(host, Status.VERIFIED)
                else -> SiteConnection(host, Status.UNVERIFIED)
            }
        }

        private fun canonicalHost(host: String) = host.removeSurrounding("[", "]").trimEnd('.').lowercase(Locale.ROOT)
    }
}
