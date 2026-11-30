// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.util.JsonWriter
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.engine.gecko.GeckoEngineSessionState
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineSessionState
import mozilla.components.concept.engine.media.RecordingDevice
import mozilla.components.concept.engine.mediasession.MediaSession
import mozilla.components.concept.engine.permission.PermissionRequest
import mozilla.components.concept.engine.prompt.PromptRequest
import mozilla.components.concept.engine.window.WindowRequest
import mozilla.components.support.base.log.logger.Logger
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import java.io.IOException
import java.io.Writer

internal class BackgroundTabSleep(
    private val store: BrowserStore,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
) : DefaultLifecycleObserver {
    private val logger = Logger("JianTabSleep")
    private var job: Job? = null

    override fun onStop(owner: LifecycleOwner) {
        job?.cancel()
        if (!enabled()) return
        job = scope.launch {
            delay(BACKGROUND_DELAY_MS)
            if (!enabled()) return@launch
            val candidates = TabSleepPolicy.candidates(store.state, System.currentTimeMillis())
            var suspended = 0
            for (tab in candidates) {
                if (!enabled()) break
                if (trySleep(tab.id)) suspended++
            }
            if (candidates.isNotEmpty()) logger.info("Background tabs inspected=${candidates.size}, suspended=$suspended")
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        job?.cancel()
        job = null
    }

    @MainThread
    private suspend fun trySleep(id: String): Boolean {
        val state = store.state
        val tab = state.findTab(id) ?: return false
        if (!TabSleepPolicy.maySleep(state, tab, System.currentTimeMillis())) return false
        val session = tab.engineState.engineSession ?: return false
        val url = tab.content.url
        val probe = SleepProbe()
        try {
            session.register(probe)
            session.flushSessionState()
            val fresh = withTimeoutOrNull(PROBE_TIMEOUT_MS) { probe.snapshot.await() } ?: return false
            if (fresh !is GeckoEngineSessionState || probe.invalidated) return false
            val valid = withContext(Dispatchers.IO) {
                matchesHistory(fresh, url, tab.content.canGoBack, tab.content.canGoForward)
            }
            if (!valid || probe.invalidated || !enabled()) return false
            probe.checkingForm = true
            session.checkForFormData(adjustPriority = false)
            if (withTimeoutOrNull(PROBE_TIMEOUT_MS) { probe.formClean.await() } != true) return false

            return synchronized(store) {
                val currentState = store.state
                val current = currentState.findTab(id) ?: return@synchronized false
                if (probe.invalidated || !enabled() ||
                    current.engineState.engineSession !== session || current.engineState.engineSessionState !== fresh ||
                    current.content.url != url || current.content.history != tab.content.history ||
                    current.content.canGoBack != tab.content.canGoBack || current.content.canGoForward != tab.content.canGoForward ||
                    current.content.loadRequest != tab.content.loadRequest ||
                    !TabSleepPolicy.maySleep(currentState, current, System.currentTimeMillis())) return@synchronized false
                store.dispatch(EngineAction.SuspendEngineSessionAction(id))
                store.state.findTab(id)?.engineState?.engineSession == null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            return false
        } finally {
            session.unregister(probe)
        }
    }

    private class SleepProbe : EngineSession.Observer {
        val snapshot = CompletableDeferred<EngineSessionState>()
        val formClean = CompletableDeferred<Boolean>()
        var checkingForm = false
        var invalidated = false
            private set

        override fun onStateUpdated(state: EngineSessionState) { snapshot.complete(state) }
        override fun onCheckForFormData(containsFormData: Boolean, adjustPriority: Boolean) {
            if (containsFormData) invalidated = true
            if (checkingForm && !adjustPriority) formClean.complete(!containsFormData)
        }
        override fun onCheckForFormDataException(throwable: Throwable) {
            invalidated = true
            formClean.complete(false)
        }
        override fun onLocationChange(url: String, hasUserGesture: Boolean) { invalidated = true }
        override fun onLoadingStateChange(loading: Boolean) { invalidated = true }
        override fun onLoadUrl() { invalidated = true }
        override fun onLoadData() { invalidated = true }
        override fun onNavigateBack() { invalidated = true }
        override fun onNavigateForward() { invalidated = true }
        override fun onGotoHistoryIndex() { invalidated = true }
        override fun onMediaActivated(mediaSessionController: MediaSession.Controller) { invalidated = true }
        override fun onMediaPlaybackStateChanged(playbackState: MediaSession.PlaybackState) { invalidated = true }
        override fun onRecordingStateChanged(devices: List<RecordingDevice>) { if (devices.isNotEmpty()) invalidated = true }
        override fun onPromptRequest(promptRequest: PromptRequest) { invalidated = true }
        override fun onContentPermissionRequest(permissionRequest: PermissionRequest) { invalidated = true }
        override fun onAppPermissionRequest(permissionRequest: PermissionRequest) { invalidated = true }
        override fun onWindowRequest(windowRequest: WindowRequest) { invalidated = true }
        override fun onCrash() { invalidated = true }
        override fun onProcessKilled() { invalidated = true }
    }

    companion object {
        private const val BACKGROUND_DELAY_MS = 30_000L
        private const val PROBE_TIMEOUT_MS = 2_500L

        // Confirm the fresh Gecko state has the displayed URL and both history bounds before closing its engine.
        private fun matchesHistory(state: GeckoEngineSessionState, url: String, back: Boolean, forward: Boolean): Boolean {
            return try {
                val buffer = SnapshotBuffer()
                JsonWriter(buffer).use(state::writeTo)
                val raw = JSONObject(buffer.toString()).getString("GECKO_STATE")
                val history = GeckoSession.SessionState.fromString(raw) ?: return false
                val index = history.currentIndex
                index in history.indices && history[index].uri == url &&
                    (index > 0) == back && (index < history.lastIndex) == forward
            } catch (_: IOException) {
                false
            } catch (_: org.json.JSONException) {
                false
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    private class SnapshotBuffer : Writer() {
        private val buffer = StringBuilder()
        override fun write(cbuf: CharArray, off: Int, len: Int) {
            if (len > 1_048_576 - buffer.length) throw IOException("Tab snapshot exceeds inspection limit")
            buffer.append(cbuf, off, len)
        }
        override fun flush() = Unit
        override fun close() = Unit
        override fun toString(): String = buffer.toString()
    }
}
