// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads.ac

import android.content.Context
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

    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        if (action is DownloadAction.RestoreDownloadsStateAction) {
            scope.launch(Dispatchers.IO) {
                HttpDownloadPart.clearPreviousPrivateParts(context)
                for (old in storage.getDownloadsList()) {
                    if (old.private || store.state.downloads.containsKey(old.id)) continue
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
        next(action)
    }
}
