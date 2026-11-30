package com.cookiejarapps.android.smartcookieweb.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.cookiejarapps.android.smartcookieweb.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState

internal object MediaSnifferDialog {
    fun show(
        context: Context,
        scope: CoroutineScope,
        sniffer: MediaSniffer,
        tab: TabSessionState,
        current: () -> TabSessionState?,
    ): AlertDialog {
        fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
        val status = TextView(context).apply {
            textSize = 14f
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setTextColor(context.getColor(R.color.jian_browser_muted))
            setText(R.string.jian_sniffer_scanning)
        }
        val rows = object : ArrayAdapter<MediaSniffer.Candidate>(
            context, android.R.layout.simple_list_item_2, android.R.id.text1,
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent)
                val item = requireNotNull(getItem(position))
                val uri = Uri.parse(item.url)
                row.findViewById<TextView>(android.R.id.text1).apply {
                    text = label(context, item, uri)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(context.getColor(R.color.jian_browser_ink))
                }
                row.findViewById<TextView>(android.R.id.text2).apply {
                    val host = uri.host.orEmpty()
                    text = if (item.playing) context.getString(R.string.jian_sniffer_playing, host) else host
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(context.getColor(R.color.jian_browser_muted))
                }
                return row
            }
        }
        val list = ListView(context).apply { adapter = rows; visibility = View.GONE }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_browser_sniffer)
            .setView(layout)
            .setPositiveButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.jian_sniffer_segments, null)
            .show()
        val segments = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        var snapshot: MediaSniffer.Snapshot? = null
        var shown: List<MediaSniffer.Candidate> = emptyList()
        var expanded = false
        var detail: AlertDialog? = null

        fun render(result: MediaSniffer.Snapshot?, loading: Boolean) {
            val media = result?.media.orEmpty()
            val pieces = result?.pieces.orEmpty()
            val next = media + if (expanded) pieces else emptyList()
            if (next != shown) {
                shown = next
                rows.setNotifyOnChange(false)
                rows.clear()
                rows.addAll(next)
                rows.notifyDataSetChanged()
            }
            list.visibility = if (next.isEmpty()) View.GONE else View.VISIBLE
            val state = when {
                result?.protected == true -> R.string.jian_sniffer_protected
                next.isNotEmpty() -> 0
                pieces.isNotEmpty() -> R.string.jian_sniffer_only_segments
                result?.blob == true -> R.string.jian_sniffer_blob
                result != null -> R.string.jian_sniffer_empty
                loading -> R.string.jian_sniffer_scanning
                else -> R.string.jian_sniffer_unavailable
            }
            status.visibility = if (state == 0) View.GONE else View.VISIBLE
            if (state != 0) status.setText(state)
            segments.visibility = if (pieces.isEmpty()) View.GONE else View.VISIBLE
            segments.text = context.getString(if (expanded) R.string.jian_sniffer_hide_segments else R.string.jian_sniffer_segments)
        }

        render(null, true)
        segments.setOnClickListener { expanded = !expanded; render(snapshot, false) }
        list.setOnItemClickListener { _, _, index, _ ->
            val item = shown.getOrNull(index) ?: return@setOnItemClickListener
            if (!MediaSniffer.matches(tab, current())) return@setOnItemClickListener
            detail = MaterialAlertDialogBuilder(context)
                .setTitle(label(context, item, Uri.parse(item.url)))
                .setMessage(item.url)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.jian_sniffer_copy) { _, _ ->
                    if (MediaSniffer.matches(tab, current()) && snapshot?.protected == false) {
                        val clip = ClipData.newPlainText(context.getString(R.string.jian_browser_sniffer), item.url)
                        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                        Toast.makeText(context, R.string.jian_sniffer_copied, Toast.LENGTH_SHORT).show()
                    }
                }.show()
        }
        val scanner = scope.launch {
            while (dialog.isShowing && MediaSniffer.matches(tab, current())) {
                val result = sniffer.snapshot(tab, current)
                if (!MediaSniffer.matches(tab, current())) break
                if (result?.protected == true) detail?.dismiss()
                if (result != null || snapshot == null) {
                    snapshot = result
                    render(result, current()?.content?.loading == true)
                }
                delay(1350)
            }
            if (dialog.isShowing) dialog.dismiss()
        }
        dialog.setOnDismissListener { scanner.cancel(); detail?.dismiss() }
        return dialog
    }

    private fun label(context: Context, item: MediaSniffer.Candidate, uri: Uri): String {
        val kind = when (item.kind) {
            MediaSniffer.Kind.HLS -> context.getString(R.string.jian_sniffer_hls)
            MediaSniffer.Kind.DASH -> context.getString(R.string.jian_sniffer_dash)
            MediaSniffer.Kind.Video -> context.getString(R.string.jian_sniffer_video)
            MediaSniffer.Kind.Audio -> context.getString(R.string.jian_sniffer_audio)
            MediaSniffer.Kind.Segment -> context.getString(R.string.jian_sniffer_segment)
        }
        val name = uri.lastPathSegment.orEmpty().filterNot { it.isISOControl() }.take(130)
        return if (name.isEmpty()) kind else context.getString(R.string.jian_sniffer_row, kind, name)
    }
}
