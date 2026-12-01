package com.cookiejarapps.android.smartcookieweb.media

import android.content.Context
import android.text.format.DateUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.ui.icons.R as Icons
import java.text.NumberFormat

internal object WebPlaybackDialog {
    private val rates = listOf(0.75, 1.0, 1.25, 1.5, 2.0)

    fun show(context: Context, scope: CoroutineScope, media: MediaSniffer, tab: TabSessionState,
        current: () -> TabSessionState?): AlertDialog {
        val padding = JianChromeStyle.dp(context, 24)
        val minimum = JianChromeStyle.dp(context, 48)
        val status = TextView(context).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            setText(R.string.jian_playback_searching)
        }
        val position = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(context.getColor(R.color.jian_browser_muted))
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
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, JianChromeStyle.dp(context, 8), padding, 0)
            addView(status)
            addView(position, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(speed, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_title)
            .setView(layout).setNegativeButton(android.R.string.cancel, null).show()
        val formatter = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
        fun rateLabel(value: Double) = context.getString(R.string.jian_playback_rate_value, formatter.format(value))

        var player: MediaSniffer.Player? = null
        var work: Job? = null
        var chooser: AlertDialog? = null
        fun show(result: MediaSniffer.Playback?) {
            val updated = result?.player
            player = updated
            val error = when (result?.error) {
                "empty" -> R.string.jian_playback_empty
                "changed" -> R.string.jian_playback_changed
                "unsupported" -> R.string.jian_playback_unsupported
                else -> if (updated == null) R.string.jian_playback_unavailable else null
            }
            status.isVisible = error != null
            error?.let(status::setText)
            position.isVisible = updated?.position != null
            updated?.position?.let { seconds ->
                val elapsed = DateUtils.formatElapsedTime(seconds.toLong())
                position.text = updated.duration?.let { duration ->
                    context.getString(R.string.jian_playback_position, elapsed, DateUtils.formatElapsedTime(duration.toLong()))
                } ?: elapsed
            }
            controls.isVisible = updated != null
            speed.isVisible = updated != null
            if (updated != null) {
                backward.isEnabled = updated.seekable
                forward.isEnabled = updated.seekable
                toggle.isEnabled = true
                speed.isEnabled = true
                val label = context.getString(if (updated.playing) R.string.jian_playback_pause else R.string.jian_playback_play)
                toggle.setImageResource(if (updated.playing) Icons.drawable.mozac_ic_pause_24 else Icons.drawable.mozac_ic_play_fill_24)
                toggle.contentDescription = label
                toggle.tooltipText = label
                speed.text = context.getString(R.string.jian_playback_rate, rateLabel(updated.rate))
            }
        }
        fun request(command: String? = null, value: Double? = null) {
            if (work?.isActive == true) return
            val target = player
            if (command != null && target == null) return
            if (!MediaSniffer.matches(tab, current())) {
                show(MediaSniffer.Playback(null, "changed"))
                return
            }
            listOf(backward, forward, toggle, speed).forEach { it.isEnabled = false }
            work = scope.launch {
                val result = media.playback(tab, current, target, command, value)
                if (!dialog.isShowing) return@launch
                show(if (MediaSniffer.matches(tab, current())) result else MediaSniffer.Playback(null, "changed"))
            }
        }

        backward.setOnClickListener { request("seek", -10.0) }
        forward.setOnClickListener { request("seek", 10.0) }
        toggle.setOnClickListener { request("toggle") }
        speed.setOnClickListener {
            val currentRate = player?.rate ?: return@setOnClickListener
            chooser = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_choose_rate)
                .setSingleChoiceItems(rates.map(::rateLabel).toTypedArray(), rates.indexOf(currentRate)) { options, index ->
                    options.dismiss()
                    request("rate", rates[index])
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        controls.isVisible = false
        speed.isVisible = false
        dialog.setOnDismissListener { work?.cancel(); chooser?.dismiss() }
        request()
        return dialog
    }
}
