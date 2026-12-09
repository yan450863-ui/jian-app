// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff

/** The actual media request's source only; never copies cookies or invents a page source. */
internal fun hlsRequestHeaders(referrer: String?): Map<String, String> =
    referrer?.let { JianDownloadHandoff.publicUrl(it, privateMode = false) }
        ?.let { mapOf("Referer" to it) } ?: emptyMap()
