// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.content.DownloadState.Status
import java.net.URI

internal object TabSleepPolicy {
    const val MIN_IDLE_MS = 2 * 60_000L
    private const val KEEP_RECENT = 3
    const val MAX_PER_BACKGROUND = 3
    private val protectedDownloads = setOf(Status.INITIATED, Status.DOWNLOADING, Status.PAUSED)

    fun candidates(state: BrowserState, now: Long, keepAliveIds: Set<String>): List<TabSessionState> {
        if (!state.restoreComplete || state.systemPermissionRequestInProgress) return emptyList()
        return state.tabs.asSequence()
            .filter { !it.content.private && it.id != state.selectedTabId && it.engineState.engineSession != null }
            .sortedByDescending { lastUsed(it) }
            .drop(KEEP_RECENT)
            .filter { maySleep(state, it, now, keepAliveIds) }
            .toList().asReversed()
            .take(MAX_PER_BACKGROUND)
    }

    fun maySleep(state: BrowserState, tab: TabSessionState, now: Long, keepAliveIds: Set<String>): Boolean {
        val used = lastUsed(tab)
        return state.restoreComplete && !state.systemPermissionRequestInProgress &&
            tab.id !in keepAliveIds && tab.id != state.selectedTabId && tab.id != state.activeWebExtensionTabId &&
            tab.lastVisibleAt > 0 && now >= used && now - used >= MIN_IDLE_MS &&
            tab.engineState.engineSession != null && tab.engineState.engineSessionState != null &&
            !tab.engineState.crashed && !tab.engineState.initializing && pageIsIdle(tab) &&
            state.downloads.values.none { it.sessionId == tab.id && it.status in protectedDownloads }
    }

    internal fun pageIsIdle(tab: TabSessionState): Boolean {
        val page = tab.content
        return !page.private && isWebPage(page.url) && !page.loading && page.firstContentfulPaint &&
            !page.hasFormData && page.recordingDevices.isEmpty() && !page.fullScreen &&
            !page.pictureInPictureEnabled && !page.isPdf && page.webAppManifest == null &&
            page.download == null && page.windowRequest == null && page.promptRequests.isEmpty() &&
            page.permissionRequestsList.isEmpty() && page.appPermissionRequestsList.isEmpty() &&
            page.share == null && page.appIntent == null && tab.mediaSessionState == null &&
            !tab.lastMediaAccessState.mediaSessionActive && !tab.listenToPageActive && !tab.readerState.active &&
            !tab.translationsState.isTranslated && !tab.translationsState.isTranslateProcessing &&
            !tab.translationsState.isRestoreProcessing
    }

    private fun lastUsed(tab: TabSessionState) = maxOf(tab.lastVisibleAt, tab.lastAccess, tab.createdAt)

    internal fun isWebPage(url: String): Boolean {
        val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return false }
        return (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null
    }
}
