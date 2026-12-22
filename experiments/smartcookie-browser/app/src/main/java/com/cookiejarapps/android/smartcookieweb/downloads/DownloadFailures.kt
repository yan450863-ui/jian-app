// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.content.Context
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.media.UnsupportedMediaException
import com.cookiejarapps.android.smartcookieweb.media.MediaExportException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import mozilla.components.browser.state.state.content.DownloadState

internal class DownloadHttpException(val status: Int) : IOException("HTTP $status")
internal class DownloadIncompleteException : IOException("Incomplete download")
internal class DownloadStorageException(cause: IOException) : IOException(cause)

internal enum class DownloadFailureReason(val label: Int) {
    Network(R.string.jian_download_failure_network),
    Timeout(R.string.jian_download_failure_timeout),
    Access(R.string.jian_download_failure_access),
    Missing(R.string.jian_download_failure_missing),
    Server(R.string.jian_download_failure_server),
    Space(R.string.jian_download_failure_space),
    Permission(R.string.jian_download_failure_permission),
    Storage(R.string.jian_download_failure_storage),
    Incomplete(R.string.jian_download_failure_incomplete),
    UnsupportedMedia(R.string.jian_media_unsupported_download),
    MediaExport(R.string.jian_media_export_failed),
    Other(R.string.jian_downloads_failed);
}

internal fun downloadFailureReason(error: Throwable, saving: Boolean = false): DownloadFailureReason {
    val causes = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(12).toList()
    if (causes.any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space left on device") == true }) {
        return DownloadFailureReason.Space
    }
    if (causes.any { it is SecurityException }) return DownloadFailureReason.Permission
    if (causes.any { it is UnsupportedMediaException }) return DownloadFailureReason.UnsupportedMedia
    if (causes.any { it is MediaExportException }) return DownloadFailureReason.MediaExport
    causes.filterIsInstance<DownloadHttpException>().firstOrNull()?.let {
        return when (it.status) {
            401, 403 -> DownloadFailureReason.Access
            404, 410 -> DownloadFailureReason.Missing
            408, 504 -> DownloadFailureReason.Timeout
            429, in 500..599 -> DownloadFailureReason.Server
            else -> DownloadFailureReason.Other
        }
    }
    if (causes.any { it is DownloadIncompleteException }) return DownloadFailureReason.Incomplete
    if (causes.any { it is SocketTimeoutException }) return DownloadFailureReason.Timeout
    if (causes.any { it is DownloadStorageException || it is FileNotFoundException }) return DownloadFailureReason.Storage
    if (saving) return DownloadFailureReason.Storage
    if (causes.any { it is IOException }) return DownloadFailureReason.Network
    return DownloadFailureReason.Other
}

/** Keeps only a short category, bound to the same task and URL. Private failures stay in memory. */
internal class DownloadFailures(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
    private val clear: () -> Unit,
) {
    private val privateFailures = ConcurrentHashMap<String, Pair<String, DownloadFailureReason>>()

    fun remember(download: DownloadState, reason: DownloadFailureReason) {
        if (download.private) privateFailures[download.id] = download.url to reason
        else write(download.id, "${reason.name}\n${download.url}")
    }

    fun reason(download: DownloadState): DownloadFailureReason? {
        if (download.status != DownloadState.Status.FAILED) return null
        if (download.private) return privateFailures[download.id]?.takeIf { it.first == download.url }?.second
        val parts = read(download.id)?.split('\n', limit = 2) ?: return null
        if (parts.size != 2 || parts[1] != download.url) return null
        return DownloadFailureReason.entries.firstOrNull { it.name == parts[0] }
    }

    fun remove(id: String) { privateFailures.remove(id); if (read(id) != null) write(id, null) }
    fun removeAll() { privateFailures.clear(); clear() }

    companion object {
        @Volatile private var instance: DownloadFailures? = null

        fun get(context: Context): DownloadFailures = instance ?: synchronized(this) {
            instance ?: context.applicationContext.getSharedPreferences("jian_download_failures", Context.MODE_PRIVATE).let { prefs ->
                DownloadFailures(
                    read = { runCatching { prefs.getString(it, null) }.getOrNull() },
                    write = { id, value -> prefs.edit().apply {
                        if (value == null) remove(id) else putString(id, value)
                    }.apply() },
                    clear = { prefs.edit().clear().apply() },
                ).also { instance = it }
            }
        }
    }
}
