// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads.ac

import android.content.Context
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.state.content.DownloadState.Status

/** Extra request context omitted by the upstream downloads database. Never stores private requests or cookies. */
internal class DownloadRequestSources(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
    private val clear: () -> Unit,
) {
    fun remember(download: DownloadState) {
        val source = download.referrerUrl?.let { JianDownloadHandoff.publicUrl(it, download.private) }
        val value = if (mayRetain(download) && source != null) "1\n${download.url}\n$source" else null
        if (read(download.id) != value) write(download.id, value)
    }

    fun restore(download: DownloadState): DownloadState {
        val saved = read(download.id) ?: return download
        val parts = saved.split('\n', limit = 3)
        val source = parts.getOrNull(2)?.let { JianDownloadHandoff.publicUrl(it, download.private) }
        if (!mayRetain(download) || parts.size != 3 || parts[0] != "1" ||
            parts[1] != download.url || source == null) {
            remove(download.id)
            return download
        }
        return download.copy(referrerUrl = source)
    }

    fun remove(id: String) = write(id, null)

    fun removeAll() = clear()

    private fun mayRetain(download: DownloadState): Boolean = !download.private &&
        download.status !in setOf(Status.COMPLETED, Status.CANCELLED) &&
        JianDownloadHandoff.publicUrl(download.url, false) != null

    companion object {
        fun create(context: Context): DownloadRequestSources {
            val preferences = context.getSharedPreferences("jian_download_request_sources", Context.MODE_PRIVATE)
            return DownloadRequestSources(
                read = { runCatching { preferences.getString(it, null) }.getOrNull() },
                write = { id, value -> preferences.edit().apply {
                    if (value == null) remove(id) else putString(id, value)
                }.apply() },
                clear = { preferences.edit().clear().apply() },
            )
        }
    }
}
