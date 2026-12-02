package com.cookiejarapps.android.smartcookieweb.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.content.DownloadState
import com.google.android.material.R as MaterialResources

internal object MediaSnifferDialog {
    fun show(
        context: Context,
        scope: CoroutineScope,
        sniffer: MediaSniffer,
        tab: TabSessionState,
        current: () -> TabSessionState?,
    ): AlertDialog {
        fun dp(value: Int) = JianChromeStyle.dp(context, value)
        val status = TextView(context).apply {
            textSize = 14f
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setTextColor(context.getColor(R.color.jian_browser_muted))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setText(R.string.jian_sniffer_scanning)
        }
        val rows = object : ArrayAdapter<MediaSniffer.Candidate>(
            context, android.R.layout.simple_list_item_2, android.R.id.text1,
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent)
                val item = requireNotNull(getItem(position))
                val uri = Uri.parse(item.url)
                row.tag = item
                row.minimumHeight = dp(56)
                row.findViewById<TextView>(android.R.id.text1).apply {
                    text = title(context, item, uri)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    textSize = 16f
                    setTextColor(context.getColor(R.color.jian_browser_ink))
                }
                row.findViewById<TextView>(android.R.id.text2).apply {
                    text = metadata(context, item, uri)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    textSize = 13f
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
            .setPositiveButton(R.string.jian_sniffer_close, null)
            .setNeutralButton(android.R.string.cancel, null)
            .show()
        val segments = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        var snapshot: MediaSniffer.Snapshot? = null
        var shown: List<MediaSniffer.Candidate> = emptyList()
        var expanded = false
        var touchingList = false
        var listScrolling = false
        var refreshFailed = false
        var detail: AlertDialog? = null
        val snapshotLock = Mutex()
        val downloaderAvailable = JianDownloadHandoff.isAvailable(context)

        fun render(result: MediaSniffer.Snapshot?, loading: Boolean) {
            val media = result?.media.orEmpty()
            val pieces = result?.pieces.orEmpty()
            val next = media + if (expanded) pieces else emptyList()
            if (next != shown) {
                val preserveScroll = list.isInTouchMode || list.selectedItemPosition < 0
                val anchorIndex = if (preserveScroll) list.firstVisiblePosition else list.selectedItemPosition
                val anchor = shown.getOrNull(anchorIndex)
                val top = list.getChildAt(anchorIndex - list.firstVisiblePosition)?.top
                shown = next
                rows.setNotifyOnChange(false)
                rows.clear()
                rows.addAll(next)
                rows.notifyDataSetChanged()
                val nextIndex = anchor?.let { previous -> next.indexOfFirst { it.sameResource(previous) } } ?: -1
                if (nextIndex >= 0 && nextIndex != anchorIndex) {
                    if (preserveScroll && top != null) list.setSelectionFromTop(nextIndex, top - list.paddingTop)
                    else list.setSelection(nextIndex)
                }
            }
            list.isVisible = next.isNotEmpty()
            val message = when {
                result?.protected == true -> context.getString(R.string.jian_sniffer_protected)
                refreshFailed && result != null -> context.getString(R.string.jian_sniffer_refresh_failed)
                media.isNotEmpty() -> context.resources.getQuantityString(R.plurals.jian_sniffer_results, media.size, media.size)
                pieces.isNotEmpty() -> context.getString(R.string.jian_sniffer_only_segments)
                result?.hasPlayback == true -> context.getString(R.string.jian_sniffer_playing_no_link)
                result?.blob == true -> context.getString(R.string.jian_sniffer_blob)
                loading -> context.getString(R.string.jian_sniffer_scanning)
                result != null -> context.getString(R.string.jian_sniffer_empty)
                else -> context.getString(R.string.jian_sniffer_unavailable)
            }
            if (status.text != message) status.text = message
            segments.isVisible = pieces.isNotEmpty()
            if (segments.isVisible) {
                val label = if (expanded) R.string.jian_sniffer_hide_segments else R.string.jian_sniffer_segments
                val buttonText = context.getString(label, pieces.size)
                if (segments.text != buttonText) segments.text = buttonText
            }
        }

        fun renderLatest() {
            if (!dialog.isShowing) return
            if (snapshot?.protected != true && (touchingList || listScrolling || detail?.isShowing == true)) return
            render(snapshot, current()?.content?.loading == true)
        }

        suspend fun refreshSnapshot(): MediaSniffer.Snapshot? = snapshotLock.withLock {
            if (!dialog.isShowing || !MediaSniffer.matches(tab, current())) return@withLock null
            val result = sniffer.snapshot(tab, current)
            if (!dialog.isShowing || !MediaSniffer.matches(tab, current())) return@withLock null
            refreshFailed = result == null
            if (result != null) snapshot = result
            if (result?.protected == true) detail?.dismiss()
            renderLatest()
            result
        }

        render(null, true)
        segments.setOnClickListener { expanded = !expanded; renderLatest() }
        val finishListTouch = Runnable {
            touchingList = false
            renderLatest()
        }
        list.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.removeCallbacks(finishListTouch)
                    touchingList = true
                }
                MotionEvent.ACTION_UP -> view.postOnAnimationDelayed(
                    finishListTouch, ViewConfiguration.getPressedStateDuration().toLong(),
                )
                MotionEvent.ACTION_CANCEL -> {
                    touchingList = false
                    view.post(finishListTouch)
                }
            }
            false
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                listScrolling = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                if (!listScrolling) view.post { renderLatest() }
            }

            override fun onScroll(view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) = Unit
        })
        list.setOnItemClickListener { _, row, _, _ ->
            val item = row.tag as? MediaSniffer.Candidate ?: return@setOnItemClickListener
            if (!MediaSniffer.matches(tab, current()) || snapshot?.contains(item) != true ||
                shown.none { it.sameResource(item) }) return@setOnItemClickListener
            val uri = Uri.parse(item.url)
            val publicUrl = JianDownloadHandoff.publicUrl(item.url, privateMode = tab.content.private)
            val canSave = publicUrl != null && item.kind in directKinds && canSaveLocally(context)
            val canHandoff = publicUrl != null && downloaderAvailable &&
                (item.kind in directKinds || item.kind == MediaSniffer.Kind.HLS)
            val body = LayoutInflater.from(context).inflate(R.layout.dialog_jian_sniffer_detail, null, false)
            body.findViewById<TextView>(R.id.sniffer_detail_source).text = metadata(context, item, uri)
            body.findViewById<TextView>(R.id.sniffer_detail_address).text = item.url
            body.findViewById<TextView>(R.id.sniffer_detail_hint).apply {
                val hint = when {
                    !canSave && !canHandoff -> R.string.jian_sniffer_copy_only
                    canHandoff && item.kind == MediaSniffer.Kind.HLS &&
                        uri.path?.endsWith(".m3u8", ignoreCase = true) != true -> R.string.jian_sniffer_hls_download_hint
                    else -> null
                }
                isVisible = hint != null
                hint?.let { setText(it) }
            }
            val actionGroup = body.findViewById<LinearLayout>(R.id.sniffer_detail_actions)
            val actionStatus = body.findViewById<TextView>(R.id.sniffer_detail_status)
            val resultDialog = MaterialAlertDialogBuilder(context)
                .setTitle(title(context, item, uri))
                .setView(body)
                .setPositiveButton(R.string.jian_sniffer_back_to_results, null)
                .create()
            val actions = mutableListOf<MaterialButton>()
            var actionJob: Job? = null
            fun addAction(label: Int, action: () -> Unit) {
                val style = if (actions.isEmpty()) MaterialResources.attr.materialButtonStyle
                    else MaterialResources.attr.materialButtonOutlinedStyle
                val button = MaterialButton(context, null, style).apply {
                    setText(label)
                    isAllCaps = false
                    minimumHeight = dp(52)
                    setOnClickListener { action() }
                }
                actionGroup.addView(button, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                actions.add(button)
            }

            fun showActionStatus(message: Int) {
                actionStatus.setText(message)
                actionStatus.isVisible = true
            }

            fun runCheckedAction(allowPieces: Boolean, failure: Int, action: () -> Boolean) {
                if (actionJob?.isActive == true) return
                actions.forEach { it.isEnabled = false }
                showActionStatus(R.string.jian_sniffer_download_checking)
                actionJob = scope.launch {
                    val latest = refreshSnapshot()
                    if (!resultDialog.isShowing) return@launch
                    val error = when {
                        !MediaSniffer.matches(tab, current()) -> R.string.jian_sniffer_result_changed
                        latest == null -> R.string.jian_sniffer_check_failed
                        !latest.contains(item, allowPieces) -> R.string.jian_sniffer_result_changed
                        !action() -> failure
                        else -> return@launch
                    }
                    actions.forEach { it.isEnabled = true }
                    showActionStatus(error)
                }
            }

            fun runDownload(handoff: Boolean) {
                val url = publicUrl ?: return
                val failure = if (handoff) R.string.jian_sniffer_download_failed else R.string.jian_sniffer_local_failed
                runCheckedAction(allowPieces = false, failure = failure) {
                    val started = if (handoff) {
                        JianDownloadHandoff.launch(context, url, privateMode = tab.content.private)
                    } else {
                        enqueueLocal(context, url, tab.id)
                    }
                    if (started) {
                        dialog.dismiss()
                        if (!handoff) Toast.makeText(context, R.string.jian_sniffer_download_queued, Toast.LENGTH_SHORT).show()
                    }
                    started
                }
            }
            if (canSave) addAction(R.string.jian_download_confirm_local) { runDownload(handoff = false) }
            if (canHandoff) addAction(R.string.jian_download_confirm_host) { runDownload(handoff = true) }
            addAction(R.string.jian_sniffer_copy) {
                runCheckedAction(allowPieces = true, failure = R.string.jian_sniffer_copy_failed) {
                    val clip = ClipData.newPlainText(context.getString(R.string.jian_browser_sniffer), item.url)
                    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    try {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    } catch (_: SecurityException) {
                        return@runCheckedAction false
                    }
                    Toast.makeText(context, R.string.jian_sniffer_copied, Toast.LENGTH_SHORT).show()
                    resultDialog.dismiss()
                    true
                }
            }
            detail = resultDialog
            resultDialog.setOnDismissListener {
                actionJob?.cancel()
                if (detail === resultDialog) {
                    detail = null
                    renderLatest()
                }
            }
            resultDialog.show()
        }
        val scanner = scope.launch {
            while (dialog.isShowing && MediaSniffer.matches(tab, current())) {
                refreshSnapshot()
                if (!MediaSniffer.matches(tab, current())) break
                delay(1350)
            }
            if (dialog.isShowing) dialog.dismiss()
        }
        dialog.setOnDismissListener {
            list.removeCallbacks(finishListTouch)
            scanner.cancel()
            detail?.dismiss()
        }
        return dialog
    }

    private val directKinds = setOf(MediaSniffer.Kind.Video, MediaSniffer.Kind.Audio)

    private fun canSaveLocally(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun enqueueLocal(context: Context, url: String, tabId: String): Boolean {
        if (!canSaveLocally(context)) return false
        val components = context.components
        val download = DownloadState(
            url = url,
            directoryPath = components.downloadFileUtils.currentDownloadLocation,
            sessionId = tabId,
        )
        components.store.dispatch(DownloadAction.AddDownloadAction(download))
        return true
    }

    private fun MediaSniffer.Candidate.sameResource(other: MediaSniffer.Candidate) =
        url == other.url && kind == other.kind

    private fun MediaSniffer.Snapshot.contains(item: MediaSniffer.Candidate, allowPieces: Boolean = true) =
        !protected && (media.any { it.sameResource(item) } || allowPieces && pieces.any { it.sameResource(item) })

    private fun title(context: Context, item: MediaSniffer.Candidate, uri: Uri): String =
        uri.lastPathSegment.orEmpty().filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .trim().take(160).ifEmpty { context.getString(kindLabel(item.kind)) }

    private fun metadata(context: Context, item: MediaSniffer.Candidate, uri: Uri): String =
        listOfNotNull(
            context.getString(kindLabel(item.kind)),
            context.getString(R.string.jian_sniffer_playing).takeIf { item.playing },
            uri.host?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")

    private fun kindLabel(kind: MediaSniffer.Kind): Int = when (kind) {
        MediaSniffer.Kind.HLS -> R.string.jian_sniffer_hls
        MediaSniffer.Kind.DASH -> R.string.jian_sniffer_dash
        MediaSniffer.Kind.Video -> R.string.jian_sniffer_video
        MediaSniffer.Kind.Audio -> R.string.jian_sniffer_audio
        MediaSniffer.Kind.Segment -> R.string.jian_sniffer_segment
    }
}
