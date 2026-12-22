// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import android.app.Dialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import com.cookiejarapps.android.smartcookieweb.downloads.showDownloadConfirmation
import com.cookiejarapps.android.smartcookieweb.ext.components
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.toolbar.BrowserToolbar
import mozilla.components.ui.icons.R as Icons

/** Each toolbar only accepts video events belonging to its current ordinary tab. */
internal class VideoToolbar(private val toolbar: BrowserToolbar, private val pages: Flow<TabSessionState?>,
    private val current: () -> TabSessionState?) {
    private val context get() = toolbar.context
    private val media get() = context.components.mediaSniffer
    private val shortcuts get() = PreferenceManager.getDefaultSharedPreferences(context)
        .getBoolean("jian_video_shortcuts", true)
    private var active: CoroutineScope? = null
    private var scan: Job? = null
    private var action: Job? = null
    private var dialog: Dialog? = null
    private var count = 0
    private var row: LinearLayout? = null
    private var hiddenPage: Pair<String, String>? = null
    private val position = IntArray(2)
    private val origin = IntArray(2)
    private val align = android.view.ViewTreeObserver.OnPreDrawListener {
        row?.let { strip ->
            val host = strip.parent as? ViewGroup ?: return@let
            toolbar.getLocationInWindow(position)
            host.getLocationInWindow(origin)
            val y = position[1] - origin[1]
            strip.visibility = if (toolbar.isShown && y >= 0 && y + toolbar.height <= host.height + 1)
                View.VISIBLE else View.INVISIBLE
            strip.y = (if (y > host.height / 2) y - strip.height else y + toolbar.height).toFloat()
            strip.x = (position[0] - origin[0]).toFloat()
            if (toolbar.width > 0 && strip.layoutParams.width != toolbar.width) {
                strip.layoutParams = strip.layoutParams.apply { width = toolbar.width }
            }
        }
        true
    }

    private fun clearRow() {
        row?.let { strip ->
            if (strip.viewTreeObserver.isAlive) strip.viewTreeObserver.removeOnPreDrawListener(align)
            (strip.parent as? ViewGroup)?.removeView(strip)
        }
        row = null
    }

    private fun update(value: Int) {
        if (count == value) return
        count = value
        clearRow()
        if (value == 0 || !PreferenceManager.getDefaultSharedPreferences(context).getBoolean("jian_video_row", true)) return
        val tab = current() ?: return
        val page = tab.id to tab.content.url
        if (hiddenPage == page) return
        val host = toolbar.rootView.findViewById<FrameLayout>(android.R.id.content) ?: return
        val height = JianChromeStyle.dp(context, 42)
        val strip = LinearLayout(context).apply {
            setBackgroundColor(SKY)
            addView(TextView(context).apply {
                text = context.getString(R.string.jian_video_count, value)
                textSize = 13f
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(JianChromeStyle.dp(context, 16), 0, 0, 0)
                setTextColor(VIOLET)
                setCompoundDrawablesRelativeWithIntrinsicBounds(Icons.drawable.mozac_ic_play_fill_24, 0, 0, 0)
                compoundDrawableTintList = android.content.res.ColorStateList.valueOf(VIOLET)
                compoundDrawablePadding = JianChromeStyle.dp(context, 8)
                setOnClickListener { open() }
            }, LinearLayout.LayoutParams(0, height, 1f))
            addView(TextView(context).apply {
                text = "查看资源  ›"
                gravity = Gravity.CENTER
                textSize = 13f
                setTextColor(OCEAN)
                setOnClickListener { open() }
            }, JianChromeStyle.dp(context, 86), height)
            addView(JianChromeStyle.icon(context, R.drawable.mozac_ic_cross_24,
                context.getString(R.string.jian_hide_video_row), iconSize = 17) {
                hiddenPage = page
                clearRow()
            }, JianChromeStyle.dp(context, 48), height)
        }
        row = strip
        host.addView(strip, FrameLayout.LayoutParams(toolbar.width, height))
        strip.viewTreeObserver.addOnPreDrawListener(align)
    }

    private fun refresh(tab: TabSessionState) {
        scan?.cancel()
        if (!media.enabled.value) return
        scan = active?.launch {
            delay(120)
            val result = media.snapshot(tab, current, shortcuts = shortcuts) ?: return@launch
            if (MediaSniffer.matches(tab, current())) update(result.media.count {
                it.kind == MediaSniffer.Kind.Video || it.kind == MediaSniffer.Kind.HLS
            })
        }
    }

    fun start(scope: CoroutineScope) {
        active = scope
        scope.launch {
            media.enabled.collect { enabled ->
                hiddenPage = null
                if (!enabled) {
                    scan?.cancel()
                    dismiss()
                    update(0)
                } else current()?.takeIf(MediaSniffer::canOpen)?.let(::refresh)
            }
        }
        scope.launch {
            pages.map { tab -> tab?.takeIf(MediaSniffer::canOpen) }
                .distinctUntilChanged { old, new -> old == null && new == null || old != null &&
                    MediaSniffer.matches(old, new) && old.content.loading == new?.content?.loading }
                .collect { tab ->
                    scan?.cancel()
                    if (tab == null || hiddenPage != (tab.id to tab.content.url)) hiddenPage = null
                    update(0)
                    if (tab != null) refresh(tab)
                }
        }
        scope.launch {
            media.videoEvents.collect { event ->
                val tab = current()?.takeIf(MediaSniffer::canOpen) ?: return@collect
                if (event.session !== tab.engineState.engineSession || event.url != tab.content.url) return@collect
                if (!media.enabled.value || event.action == "toolbox") return@collect
                if (event.action == "changed") refresh(tab)
                else if (shortcuts && toolbar.hasWindowFocus() && action?.isActive != true && dialog?.isShowing != true) {
                    action = scope.launch { quick(tab, event) }
                }
            }
        }
    }

    fun dismiss() {
        action?.cancel()
        dialog?.dismiss()
        dialog = null
    }

    fun stop() {
        active = null
        scan?.cancel()
        dismiss()
        update(0)
    }

    fun toggle() {
        media.setActive(!media.enabled.value)
        Toast.makeText(context, if (media.enabled.value) "嗅探已开启，长按可查看资源" else "嗅探已关闭", Toast.LENGTH_SHORT).show()
    }

    fun open() {
        if (!media.enabled.value) return
        val tab = current()?.takeIf(MediaSniffer::canOpen) ?: return
        val scope = active ?: return
        dialog?.dismiss()
        dialog = MediaSnifferDialog.show(context, scope, media, tab, webControls = {
            if (MediaSniffer.matches(tab, current())) {
                dialog = WebPlaybackDialog.show(context, scope, media, tab, pages, current)
            }
        }, current = current)
    }

    // A webpage shortcut may only act on the video under the trusted tap. Never guess from list order.
    private suspend fun quick(tab: TabSessionState, event: MediaSniffer.VideoEvent) {
        val scope = active ?: return
        fun valid() = MediaSniffer.matches(tab, current()) && active === scope && shortcuts
        fun choose() { if (valid()) open() }
        val url = event.source?.let { JianDownloadHandoff.publicUrl(it, false) } ?: return choose()
        val player = media.playbackChoices(tab, current)?.players?.firstOrNull {
            it.video && it.frameId == "0" && it.id == event.playerId
        } ?: return choose()
        suspend fun checked() = media.playback(tab, current, player, "downloadSource")
            ?.takeIf { it.error == null && it.downloadUrl == url }?.player
        suspend fun candidate() = media.snapshot(tab, current, url)?.media?.singleOrNull {
            it.url == url && it.kind in setOf(MediaSniffer.Kind.Video, MediaSniffer.Kind.HLS)
        }
        val item = candidate() ?: return choose()
        val target = checked() ?: return choose()
        if (!valid() || !toolbar.hasWindowFocus()) return
        if (event.action == "preview") {
            if (target.playing && media.playback(tab, current, target, "pause")?.player?.playing != false) return choose()
            val at = target.position?.takeIf { it < (target.duration ?: 0.0) } ?: 0.0
            val related = media.snapshot(tab, current, url)?.media.orEmpty().filter {
                it.kind in setOf(MediaSniffer.Kind.Video, MediaSniffer.Kind.HLS) && JianDownloadHandoff.publicUrl(it.url, false) != null
            }
            if (valid() && !HlsPlaybackActivity.open(context, item, tab.content.title, (at * 1000).toLong(), related)) choose()
            return
        }
        if (!MediaDownloads.canSave(context)) return choose()
        var saving = false
        dialog = showDownloadConfirmation(context, MediaDownloads.proposal(context, item, tab.content.title, tab.id),
            valid = ::valid, local = { named, prompt ->
                if (!saving) {
                    saving = true
                    scope.launch {
                        val same = candidate()?.kind == item.kind && checked() != null
                        if (!prompt.isShowing) return@launch
                        if (same && valid()) MediaDownloads.enqueue(context, named, item.kind)
                        else Toast.makeText(context, R.string.jian_sniffer_row_changed, Toast.LENGTH_SHORT).show()
                        prompt.dismiss()
                    }
                }
            }, host = null)
    }
}
