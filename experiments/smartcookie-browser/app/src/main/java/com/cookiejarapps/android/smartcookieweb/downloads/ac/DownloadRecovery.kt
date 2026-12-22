// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads.ac

import android.content.Context
import com.cookiejarapps.android.smartcookieweb.downloads.DownloadFailures
import com.cookiejarapps.android.smartcookieweb.downloads.DownloadRenamer
import com.cookiejarapps.android.smartcookieweb.downloads.DownloadRenameJournal
import com.cookiejarapps.android.smartcookieweb.media.MediaDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.content.DownloadState.Status
import mozilla.components.feature.downloads.DownloadStorage
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import mozilla.components.support.utils.DownloadFileUtils

internal class DownloadRecovery(
    private val context: Context,
    private val scope: CoroutineScope,
    private val files: DownloadFileUtils,
) : Middleware<BrowserState, BrowserAction> {
    private val storage by lazy { DownloadStorage(context) }
    private val sources by lazy { DownloadRequestSources.create(context) }
    private val failures by lazy { DownloadFailures.get(context) }

    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        if (action is DownloadAction.RestoreDownloadsStateAction) {
            scope.launch(Dispatchers.IO) {
                HttpDownloadPart.clearPreviousPrivateParts(context)
                for (stored in storage.getDownloadsList()) {
                    if (stored.private || store.state.downloads.containsKey(stored.id)) continue
                    val old = sources.restore(runCatching { DownloadRenamer.recover(context, files, stored) }.getOrDefault(stored))
                    val part = if (old.isHttpTransfer()) runCatching { HttpDownloadPart(context, old) }.getOrNull() else null
                    val restored = when (old.status) {
                        Status.COMPLETED -> {
                            part?.exclusive { part.clear() }
                            if (!files.fileExists(old.directoryPath, old.fileName)) continue
                            old
                        }
                        Status.CANCELLED -> { part?.exclusive { part.clear() }; old }
                        else -> {
                            val offset = part?.size() ?: 0L
                            old.copy(status = if (part != null && old.status != Status.FAILED) Status.PAUSED else Status.FAILED,
                                currentBytesCopied = offset, contentLength = part?.checkpoint()?.total ?: old.contentLength)
                        }
                    }
                    store.dispatch(DownloadAction.UpdateDownloadAction(restored))
                }
            }
            return
        }
        if (action is DownloadAction.RemoveDownloadAction) {
            val old = store.state.downloads[action.downloadId]
            if (old != null && old.isHttpTransfer() && old.status in setOf(Status.COMPLETED, Status.CANCELLED, Status.FAILED)) {
                scope.launch(Dispatchers.IO) {
                    runCatching { HttpDownloadPart(context, old) }.getOrNull()?.let { it.exclusive { it.clear() } }
                }
            }
        }
        val removedIds = if (action is DownloadAction.RemoveAllDownloadsAction) store.state.downloads.keys.toSet() else emptySet()
        next(action)
        when (action) {
            is DownloadAction.AddDownloadAction -> store.state.downloads[action.download.id]?.let(sources::remember)
            is DownloadAction.UpdateDownloadAction -> store.state.downloads[action.download.id]?.let(sources::remember)
            is DownloadAction.RemoveDownloadAction -> {
                sources.remove(action.downloadId)
                MediaDownloads.forget(context, action.downloadId)
            }
            is DownloadAction.RemoveAllDownloadsAction -> {
                sources.removeAll()
                removedIds.forEach { MediaDownloads.forget(context, it) }
            }
            else -> Unit
        }
        if (action is DownloadAction.UpdateDownloadAction &&
            (action.download.status == Status.COMPLETED || action.download.status == Status.CANCELLED)) {
            MediaDownloads.forget(context, action.download.id)
        }
        when (action) {
            is DownloadAction.AddDownloadAction -> if (action.download.status != Status.FAILED) failures.remove(action.download.id)
            is DownloadAction.UpdateDownloadAction -> if (action.download.status != Status.FAILED) failures.remove(action.download.id)
            is DownloadAction.RemoveDownloadAction -> {
                failures.remove(action.downloadId)
                DownloadRenameJournal.create(context).remove(action.downloadId)
            }
            is DownloadAction.RemoveAllDownloadsAction -> {
                failures.removeAll()
                val journal = DownloadRenameJournal.create(context)
                scope.launch(Dispatchers.IO) { removedIds.forEach(journal::remove) }
            }
            else -> Unit
        }
    }
}
