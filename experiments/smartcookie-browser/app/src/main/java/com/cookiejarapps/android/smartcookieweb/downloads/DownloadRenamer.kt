// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.support.utils.DownloadFileUtils

internal enum class DownloadRenameResult { Done, Invalid, Missing, Exists, Failed }

internal fun renameCompletedDownload(download: DownloadState, requested: String, exists: (String) -> Boolean,
    rename: (String, String) -> String?, commit: (String) -> Unit): DownloadRenameResult {
    val oldName = download.fileName?.let(DownloadNames::valid) ?: return DownloadRenameResult.Missing
    if (download.status != DownloadState.Status.COMPLETED) return DownloadRenameResult.Failed
    val name = DownloadNames.edited(requested, oldName) ?: return DownloadRenameResult.Invalid
    if (!exists(oldName)) return DownloadRenameResult.Missing
    if (name == oldName) return DownloadRenameResult.Done
    if (exists(name)) return DownloadRenameResult.Exists
    val actualName = rename(oldName, name) ?: return DownloadRenameResult.Failed
    commit(actualName)
    return DownloadRenameResult.Done
}

internal object DownloadRenamer {
    private val lock = Mutex()

    suspend fun rename(context: Context, store: BrowserStore, files: DownloadFileUtils,
        shown: DownloadState, requested: String): DownloadRenameResult = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            val live = store.state.downloads[shown.id]
            if (live == null || live.status != DownloadState.Status.COMPLETED || live.fileName != shown.fileName ||
                live.directoryPath != shown.directoryPath || live.private != shown.private) return@withLock DownloadRenameResult.Failed
            try {
                var renamed: String? = null
                val result = renameCompletedDownload(live, requested,
                    exists = { files.fileExists(live.directoryPath, it) },
                    rename = { old, new -> renameFile(context, files, live.directoryPath, old, new) },
                    commit = { renamed = it })
                renamed?.let { name ->
                    store.dispatch(DownloadAction.UpdateDownloadAction(live.copy(fileName = name)))
                    live.notificationId?.let { id -> runCatching {
                        context.getSystemService(NotificationManager::class.java)?.cancel(id)
                    } }
                }
                result
            } catch (_: IOException) { DownloadRenameResult.Failed
            } catch (_: SecurityException) { DownloadRenameResult.Failed
            } catch (_: IllegalArgumentException) { DownloadRenameResult.Failed
            } catch (_: IllegalStateException) { DownloadRenameResult.Failed }
        }
    }

    private fun renameFile(context: Context, files: DownloadFileUtils, directory: String, old: String, name: String): String? {
        val uri = files.findDownloadFileUri(old, directory) ?: return null
        if (uri.scheme == "file") {
            val parent = File(directory).canonicalFile
            val from = File(parent, old).canonicalFile
            val to = File(parent, name).canonicalFile
            if (from.parentFile != parent || to.parentFile != parent || !from.isFile) return null
            Files.move(from.toPath(), to.toPath())
            runCatching { MediaScannerConnection.scanFile(context, arrayOf(from.path, to.path), null, null) }
            return name
        }
        val resolver = context.contentResolver
        val renamed = when {
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.renameDocument(resolver, uri, name) ?: return null
            uri.authority == MediaStore.AUTHORITY -> {
                if (resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) != 1) return null
                uri
            }
            else -> return null
        }
        return runCatching {
            resolver.query(renamed, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: name
    }
}
