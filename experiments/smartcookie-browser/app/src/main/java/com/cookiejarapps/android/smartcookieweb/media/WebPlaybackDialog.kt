package com.cookiejarapps.android.smartcookieweb.media

import android.content.Context
import android.content.res.ColorStateList
import android.text.format.DateUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.ui.icons.R as Icons
import java.text.NumberFormat
import kotlin.math.roundToInt

internal object WebPlaybackDialog {
    private val rates = listOf(0.75, 1.0, 1.25, 1.5, 2.0)
    private const val TIMELINE_STEPS = 10_000
    private const val LIVE_EDGE_TOLERANCE_SECONDS = 3.0

    fun show(context: Context, scope: CoroutineScope, media: MediaSniffer, tab: TabSessionState, pages: Flow<TabSessionState?>,
        current: () -> TabSessionState?): AlertDialog {
        val padding = JianChromeStyle.dp(context, 24)
        val minimum = JianChromeStyle.dp(context, 48)
        val status = TextView(context).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setText(R.string.jian_playback_searching)
        }
        val position = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(context.getColor(R.color.jian_browser_muted))
            isVisible = false
        }
        val timeline = AppCompatSeekBar(context).apply {
            max = TIMELINE_STEPS
            minimumHeight = minimum
            contentDescription = context.getString(R.string.jian_playback_timeline)
            val tint = ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(context.getColor(R.color.jian_browser_disabled), context.getColor(R.color.jian_browser_reading_ink)),
            )
            progressTintList = tint
            thumbTintList = tint
            isVisible = false
        }
        val controls = LinearLayout(context).apply { gravity = Gravity.CENTER }
        val backward = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.jian_playback_backward)
            contentDescription = context.getString(R.string.jian_playback_backward_description)
            minimumHeight = minimum
            isAllCaps = false
        }
        val toggle = JianChromeStyle.icon(context, Icons.drawable.mozac_ic_play_fill_24,
            context.getString(R.string.jian_playback_play), JianChromeStyle.Tone.Reading) {}
        val forward = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.jian_playback_forward)
            contentDescription = context.getString(R.string.jian_playback_forward_description)
            minimumHeight = minimum
            isAllCaps = false
        }
        controls.addView(backward, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        controls.addView(toggle, LinearLayout.LayoutParams(minimum, minimum).apply {
            marginStart = JianChromeStyle.dp(context, 8)
            marginEnd = marginStart
        })
        controls.addView(forward, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        val speed = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            minimumHeight = minimum
            isAllCaps = false
        }
        val selector = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            minimumHeight = minimum
            isAllCaps = false
            isVisible = false
        }
        val quality = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            minimumHeight = minimum
            isAllCaps = false
            isVisible = false
        }
        val goLive = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.jian_playback_go_live)
            minimumHeight = minimum
            isAllCaps = false
            isVisible = false
        }
        val mute = JianChromeStyle.icon(context, Icons.drawable.mozac_ic_audio_24,
            context.getString(R.string.jian_playback_mute), JianChromeStyle.Tone.Reading) {}.apply { isVisible = false }
        val download = JianChromeStyle.icon(context, R.drawable.jian_chrome_download,
            context.getString(R.string.jian_playback_download), JianChromeStyle.Tone.Download) {}.apply { isVisible = false }
        val preview = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.jian_sniffer_play_hls)
            minimumHeight = minimum
            isVisible = false
        }
        listOf(speed, selector, quality, goLive, backward, forward).forEach { it.mediaStyle() }
        preview.mediaStyle(primary = true)
        toggle.tile(0xffe8eef5.toInt(), 28)
        val tools = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(speed, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(mute, LinearLayout.LayoutParams(minimum, minimum).apply {
                marginStart = JianChromeStyle.dp(context, 8)
            })
            addView(download, LinearLayout.LayoutParams(minimum, minimum).apply {
                marginStart = JianChromeStyle.dp(context, 8)
            })
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, JianChromeStyle.dp(context, 8), padding, 0)
            addView(status)
            addView(selector, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(position, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(timeline, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(goLive, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(tools, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(quality, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val body = ScrollView(context).apply { addView(layout) }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_title)
            .setView(body)
            .setNegativeButton(R.string.jian_playback_close, null)
            .setPositiveButton(R.string.jian_playback_refresh, null)
            .show()
        val refresh = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val formatter = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
        fun rateLabel(value: Double) = context.getString(R.string.jian_playback_rate_value, formatter.format(value))

        var player: MediaSniffer.Player? = null
        var candidates = emptyList<MediaSniffer.Player>()
        var work: Job? = null
        var chooser: android.app.Dialog? = null
        var dragging = false
        var cancelledDrag = false
        var leftPage = false
        var revision = 0L

        fun currentPage() = current()?.takeUnless { leftPage }

        fun targetLabel(candidate: MediaSniffer.Player, index: Int): String = context.getString(
            if (candidate.video) R.string.jian_playback_video_target else R.string.jian_playback_audio_target,
            index + 1,
        )

        fun showTime(seconds: Double, duration: Double?) {
            val elapsed = DateUtils.formatElapsedTime(seconds.toLong())
            val label = duration?.let {
                context.getString(R.string.jian_playback_position, elapsed, DateUtils.formatElapsedTime(it.toLong()))
            } ?: elapsed
            if (position.text != label) {
                position.text = label
                ViewCompat.setStateDescription(timeline, label)
            }
        }

        fun showTimeline(updated: MediaSniffer.Player?) {
            val duration = updated?.duration
            val seconds = updated?.position
            val liveLag = updated?.liveLag?.takeIf { duration == null }
            position.isVisible = seconds != null || liveLag != null
            goLive.isVisible = liveLag != null
            goLive.isEnabled = liveLag != null && liveLag > LIVE_EDGE_TOLERANCE_SECONDS
            if (liveLag != null) {
                val label = if (goLive.isEnabled) {
                    context.getString(R.string.jian_playback_live_behind, DateUtils.formatElapsedTime(liveLag.toLong()))
                } else context.getString(R.string.jian_playback_live_at_edge)
                if (position.text != label) position.text = label
            } else if (seconds != null) showTime(seconds, duration)
            timeline.isVisible = updated?.seekable == true && duration != null && seconds != null
            if (timeline.isVisible && duration != null && seconds != null) {
                timeline.progress = ((seconds / duration).coerceIn(0.0, 1.0) * TIMELINE_STEPS).roundToInt()
                timeline.keyProgressIncrement = (10.0 / duration * TIMELINE_STEPS).roundToInt().coerceIn(1, TIMELINE_STEPS)
            }
        }

        fun showPlayer(updated: MediaSniffer.Player?) {
            player = updated
            if (updated != null) candidates = candidates.map { if (updated.sameTarget(it)) updated else it }
            val targetIndex = candidates.indexOfFirst { it.sameTarget(updated) }
            selector.isVisible = candidates.size > 1 || (candidates.isNotEmpty() && updated == null)
            selector.isEnabled = selector.isVisible
            if (selector.isVisible) {
                selector.text = if (targetIndex < 0) context.getText(R.string.jian_playback_choose_player) else
                    context.getString(R.string.jian_playback_switch_player, targetLabel(candidates[targetIndex], targetIndex))
            }
            showTimeline(updated)
            controls.isVisible = updated != null
            tools.isVisible = updated != null
            val muted = updated?.muted
            mute.isVisible = muted != null
            if (muted != null) {
                mute.isEnabled = true
                val label = context.getString(if (muted) R.string.jian_playback_unmute else R.string.jian_playback_mute)
                if (mute.contentDescription != label || ViewCompat.getStateDescription(mute) == null) {
                    mute.setImageResource(if (muted) Icons.drawable.mozac_ic_audio_muted_24 else Icons.drawable.mozac_ic_audio_24)
                    mute.contentDescription = label
                    mute.tooltipText = label
                    ViewCompat.setStateDescription(mute, context.getString(
                        if (muted) R.string.jian_playback_muted else R.string.jian_playback_not_muted,
                    ))
                }
            }
            download.isVisible = updated?.video == true
            preview.isVisible = updated?.video == true && !tab.content.private
            quality.isVisible = updated?.video == true && updated.qualities.size > 1
            if (quality.isVisible) {
                quality.text = updated?.quality?.let { context.getString(R.string.jian_playback_quality_value, it) }
                    ?: context.getText(R.string.jian_playback_quality)
            }
            if (updated != null) {
                backward.isEnabled = updated.seekable
                forward.isEnabled = updated.seekable
                toggle.isEnabled = true
                speed.isEnabled = true
                quality.isEnabled = true
                download.isEnabled = true
                preview.isEnabled = true
                timeline.isEnabled = true
                val label = context.getString(if (updated.playing) R.string.jian_playback_pause else R.string.jian_playback_play)
                if (toggle.contentDescription != label) {
                    toggle.setImageResource(if (updated.playing) Icons.drawable.mozac_ic_pause_24 else Icons.drawable.mozac_ic_play_fill_24)
                    toggle.contentDescription = label
                    toggle.tooltipText = label
                }
                val rate = context.getString(R.string.jian_playback_rate, rateLabel(updated.rate))
                if (speed.text != rate) speed.text = rate
            }
        }

        fun showResult(result: MediaSniffer.Playback?, samePage: Boolean) {
            val updated = result?.player
            val error = when (result?.error) {
                "empty" -> R.string.jian_playback_empty
                "unsupported" -> R.string.jian_playback_unsupported
                "qualityFailed" -> R.string.jian_playback_quality_failed
                "downloadUnavailable" -> R.string.jian_playback_download_missing
                "changed" -> if (samePage) R.string.jian_playback_changed else R.string.jian_playback_page_changed
                else -> if (updated == null) R.string.jian_playback_unavailable else null
            }
            status.isVisible = error != null
            error?.let(status::setText)
            refresh.isVisible = samePage
            refresh.isEnabled = samePage
            refresh.setText(if (error == null) R.string.jian_playback_refresh else R.string.jian_playback_retry)
            showPlayer(updated)
            if (updated == null) chooser?.dismiss()
        }

        fun leavePage() {
            if (leftPage) return
            leftPage = true
            revision++
            work?.cancel()
            candidates = emptyList()
            showResult(MediaSniffer.Playback(null, "changed"), samePage = false)
        }

        fun request(command: String? = null, value: Double? = null, target: MediaSniffer.Player? = player,
                    openPreview: Boolean = false) {
            if (!dialog.isShowing || leftPage || work?.isActive == true || dragging) return
            if (command != null && target == null) return
            if (!MediaSniffer.matches(tab, currentPage())) {
                leavePage()
                return
            }
            status.setText(when (command) {
                null, "status" -> R.string.jian_playback_searching
                "quality" -> R.string.jian_playback_quality_pending
                else -> R.string.jian_playback_processing
            })
            status.isVisible = true
            revision++
            listOf(backward, forward, toggle, speed, timeline, selector, quality, goLive, mute, download, preview).forEach { it.isEnabled = false }
            refresh.isEnabled = false
            work = scope.launch {
                val choices = if (command == null) media.playbackChoices(tab, ::currentPage) else null
                val initial = if (command != null && target != null) media.playback(tab, ::currentPage, target, command, value) else null
                val result = if (command == "quality" && target != null && initial?.error == "qualityPending") {
                    media.awaitPlaybackQuality(tab, ::currentPage, target)
                } else initial
                if (!dialog.isShowing) return@launch
                if (!MediaSniffer.matches(tab, currentPage())) {
                    leavePage()
                } else if (command == null) {
                    candidates = choices?.players.orEmpty()
                    val updated = candidates.firstOrNull { it.sameTarget(target) } ?: candidates.firstOrNull()
                    showResult(MediaSniffer.Playback(updated, choices?.error), samePage = true)
                } else {
                    if (target != null && command == "quality") {
                        candidates = candidates.mapNotNull { if (target.sameTarget(it)) result?.player else it }
                    } else if (target != null && result?.error == "changed") {
                        candidates = candidates.filterNot(target::sameTarget)
                    }
                    showResult(result, samePage = true)
                    val source = result?.downloadUrl
                    if (command == "downloadSource" && source != null && result.error == null && target != null) {
                        if (openPreview) {
                            val item = media.snapshot(tab, ::currentPage, source)?.media?.firstOrNull {
                                it.url == source && (it.kind == MediaSniffer.Kind.Video || it.kind == MediaSniffer.Kind.HLS)
                            }
                            val checked = media.playback(tab, ::currentPage, target, "downloadSource")
                            if (!dialog.isShowing || !MediaSniffer.matches(tab, currentPage())) return@launch
                            if (item == null || checked?.downloadUrl != source || checked.error != null) {
                                status.setText(R.string.jian_playback_download_missing)
                                status.isVisible = true
                                return@launch
                            }
                            if (checked.player?.playing == true) media.playback(tab, ::currentPage, target, "pause")
                            val at = checked.player?.position?.takeIf { it < (checked.player.duration ?: 0.0) } ?: 0.0
                            if (dialog.isShowing && MediaSniffer.matches(tab, currentPage()) &&
                                HlsPlaybackActivity.open(context, item, tab.content.title, (at * 1000).toLong())) dialog.dismiss()
                            return@launch
                        }
                        chooser = MediaSnifferDialog.show(context, scope, media, tab,
                            MediaSnifferDialog.PlaybackDownload(source) {
                                val updated = media.playback(tab, ::currentPage, target, "downloadSource")
                                updated?.error == null && updated?.downloadUrl == source
                            }, current = ::currentPage)
                    }
                }
            }
        }

        timeline.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancelledDrag = true
            false
        }
        timeline.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val duration = player?.duration ?: return
                val fraction = progress.toDouble() / TIMELINE_STEPS
                showTime(duration * fraction, duration)
                if (!dragging) request("seekFraction", fraction)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                dragging = true
                cancelledDrag = false
                revision++
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                dragging = false
                if (cancelledDrag || !dialog.isShowing) showTimeline(player)
                else request("seekFraction", seekBar.progress.toDouble() / TIMELINE_STEPS)
            }
        })

        backward.setOnClickListener { request("seek", -10.0) }
        forward.setOnClickListener { request("seek", 10.0) }
        toggle.setOnClickListener { player?.let { request(if (it.playing) "pause" else "play") } }
        goLive.setOnClickListener { request("goLive") }
        mute.setOnClickListener { player?.muted?.let { request(if (it) "unmute" else "mute") } }
        refresh.setOnClickListener { request() }
        download.setOnClickListener { if (chooser?.isShowing != true) request("downloadSource") }
        preview.setOnClickListener { if (chooser?.isShowing != true) request("downloadSource", openPreview = true) }
        quality.setOnClickListener {
            val target = player ?: return@setOnClickListener
            if (chooser?.isShowing == true || target.qualities.size < 2) return@setOnClickListener
            val labels = target.qualities.map { context.getString(R.string.jian_playback_resolution, it) }
            val picker = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_quality)
                .setSingleChoiceItems(labels.toTypedArray(), target.qualities.indexOf(target.quality)) { options, index ->
                    options.dismiss()
                    val selected = target.qualities[index]
                    if (target.sameTarget(player) && player?.qualities?.contains(selected) == true) {
                        request("quality", selected.toDouble())
                    }
                }.setNegativeButton(android.R.string.cancel, null).create()
            chooser = picker
            picker.setOnDismissListener { if (chooser === picker) chooser = null }
            picker.show()
        }
        selector.setOnClickListener {
            if (chooser?.isShowing == true || candidates.isEmpty()) return@setOnClickListener
            val choices = candidates
            val labels = choices.mapIndexed { index, candidate ->
                val name = targetLabel(candidate, index)
                candidate.duration?.let {
                    context.getString(R.string.jian_playback_target_duration, name, DateUtils.formatElapsedTime(it.toLong()))
                } ?: name
            }
            val picker = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_choose_player)
                .setSingleChoiceItems(labels.toTypedArray(), choices.indexOfFirst { it.sameTarget(player) }) { options, index ->
                    options.dismiss()
                    val selected = choices[index]
                    candidates.firstOrNull(selected::sameTarget)?.let { request("status", target = it) }
                }.setNegativeButton(android.R.string.cancel, null).create()
            chooser = picker
            picker.setOnDismissListener { if (chooser === picker) chooser = null }
            picker.show()
        }
        speed.setOnClickListener {
            val selectedPlayer = player ?: return@setOnClickListener
            if (chooser?.isShowing == true) return@setOnClickListener
            val picker = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_choose_rate)
                .setSingleChoiceItems(rates.map(::rateLabel).toTypedArray(), rates.indexOf(selectedPlayer.rate)) { options, index ->
                    options.dismiss()
                    if (selectedPlayer.sameTarget(player)) {
                        request("rate", rates[index])
                    }
                }.setNegativeButton(android.R.string.cancel, null).create()
            chooser = picker
            picker.setOnDismissListener { if (chooser === picker) chooser = null }
            picker.show()
        }
        controls.isVisible = false
        tools.isVisible = false
        val updates = scope.launch {
            while (dialog.isShowing && !leftPage) {
                delay(1_000)
                val target = player ?: continue
                if (!dialog.isShowing || leftPage || dragging || work?.isActive == true) continue
                if (!MediaSniffer.matches(tab, currentPage())) {
                    leavePage()
                    break
                }
                val since = revision
                val result = media.playback(tab, ::currentPage, target, "status")
                if (!dialog.isShowing || since != revision || dragging) continue
                if (!MediaSniffer.matches(tab, currentPage())) {
                    leavePage()
                } else if (result?.player == null || result.error != null) {
                    if (result?.error == "changed") candidates = candidates.filterNot(target::sameTarget)
                    showResult(result, samePage = true)
                } else {
                    showPlayer(result.player)
                }
            }
        }
        val pageWatch = scope.launch {
            pages.first { !MediaSniffer.matches(tab, it) }
            if (dialog.isShowing) leavePage()
        }
        dialog.setOnDismissListener {
            pageWatch.cancel()
            updates.cancel()
            work?.cancel()
            chooser?.dismiss()
        }
        request()
        return dialog
    }
}
