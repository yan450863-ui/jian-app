// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads.ac

import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.concept.fetch.Headers
import mozilla.components.concept.fetch.Response

internal fun DownloadState.isHttpTransfer() = isHttpDownloadUrl(url)

internal fun DownloadState.Status.canCancelFromQueue() =
    this == DownloadState.Status.DOWNLOADING || this == DownloadState.Status.PAUSED

internal fun isHttpDownloadUrl(url: String): Boolean =
    url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

internal data class HttpCheckpoint(val url: String, val tag: String, val total: Long)

internal object ResumePolicy {
    private val range = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
    private val etag = Regex("\"[\\x21\\x23-\\x7e\\x80-\\xff]*\"")

    private fun identity(headers: Headers): Boolean = headers.getAll("Content-Encoding").let {
        it.isEmpty() || (it.size == 1 && it[0].equals("identity", ignoreCase = true))
    }

    fun declaredLength(headers: Headers): Long? = if (identity(headers)) {
        headers.getAll("Content-Length").singleOrNull()?.toLongOrNull()?.takeIf { it >= 0 }
    } else null

    fun strongTag(value: String): Boolean = value.length <= 512 && etag.matches(value)

    fun checkpoint(response: Response): HttpCheckpoint? {
        if (response.status != 200 || !isHttpDownloadUrl(response.url) || response.url.length > 8192 ||
            response.headers.getAll("Content-Range").isNotEmpty()) return null
        val tag = response.headers.getAll("ETag").singleOrNull()?.takeIf(::strongTag) ?: return null
        val total = declaredLength(response.headers)?.takeIf { it > 0 } ?: return null
        return HttpCheckpoint(response.url, tag, total)
    }

    fun accepts(response: Response, previous: HttpCheckpoint, offset: Long): Boolean {
        if (response.status != 206 || offset !in 1 until previous.total || response.url != previous.url ||
            response.headers.getAll("ETag").singleOrNull() != previous.tag || !identity(response.headers)) return false
        val actual = response.headers.getAll("Content-Range").singleOrNull()?.let(range::matchEntire) ?: return false
        return actual.groupValues[1].toLongOrNull() == offset &&
            actual.groupValues[2].toLongOrNull() == previous.total - 1 &&
            actual.groupValues[3].toLongOrNull() == previous.total &&
            declaredLength(response.headers) == previous.total - offset
    }
}
