package com.cookiejarapps.android.smartcookieweb.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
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
import com.cookiejarapps.android.smartcookieweb.databinding.JianSnifferResultRowBinding
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import com.cookiejarapps.android.smartcookieweb.downloads.DownloadNames
import com.cookiejarapps.android.smartcookieweb.downloads.showDownloadConfirmation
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
    data class PlaybackDownload(val url: String, val stillSelected: suspend () -> Boolean)

    fun show(
        context: Context,
        scope: CoroutineScope,
        sniffer: MediaSniffer,
        tab: TabSessionState,
        playbackDownload: PlaybackDownload? = null,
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
        val downloaderAvailable = JianDownloadHandoff.isAvailable(context)
        fun hlsPlaybackUrl(item: MediaSniffer.Candidate): String? =
            if (playbackDownload == null && item.kind == MediaSniffer.Kind.HLS) {
                JianDownloadHandoff.publicUrl(item.url, tab.content.private)
            } else null

        fun hlsQuickDownloadUrl(item: MediaSniffer.Candidate): String? =
            if (downloaderAvailable) hlsPlaybackUrl(item) else null

        lateinit var openResult: (MediaSniffer.Candidate) -> Unit
        lateinit var playResult: (MediaSniffer.Candidate) -> Unit
        lateinit var downloadResult: (MediaSniffer.Candidate) -> Unit
        val rows = object : ArrayAdapter<MediaSniffer.Candidate>(context, 0) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView?.let(JianSnifferResultRowBinding::bind)
                    ?: JianSnifferResultRowBinding.inflate(LayoutInflater.from(context), parent, false).apply {
                        snifferResultDetails.background = JianChromeStyle.background(context)
                        snifferResultDetails.isFocusable = true
                        snifferResultPlay.background = JianChromeStyle.background(context, tone = JianChromeStyle.Tone.Reading)
                        snifferResultPlay.isFocusable = true
                        snifferResultDownload.background = JianChromeStyle.background(context, tone = JianChromeStyle.Tone.Download)
                        snifferResultDownload.isFocusable = true
                    }
                val item = requireNotNull(getItem(position))
                val uri = Uri.parse(item.url)
                val title = title(context, item, uri)
                val source = metadata(context, item, uri)
                val canPlay = hlsPlaybackUrl(item) != null
                val canHandoff = hlsQuickDownloadUrl(item) != null
                row.snifferResultTitle.text = title
                row.snifferResultSource.text = source
                row.snifferResultDetails.apply {
                    contentDescription = "$title, $source"
                    setOnClickListener { openResult(item) }
                }
                row.snifferResultPlay.apply {
                    isVisible = canPlay
                    contentDescription = context.getString(R.string.jian_sniffer_play_hls_named, title)
                    tooltipText = context.getString(R.string.jian_sniffer_play_hls)
                    setOnClickListener { playResult(item) }
                }
                row.snifferResultDownload.apply {
                    isVisible = canHandoff || playbackDownload == null && localDownloadUrl(context, item, tab.content.private) != null
                    val label = if (canHandoff) R.string.jian_sniffer_hls_download_named else R.string.jian_sniffer_download_named
                    val tooltip = if (canHandoff) R.string.jian_download_confirm_host else R.string.jian_download_confirm_local
                    contentDescription = context.getString(label, title)
                    tooltipText = context.getString(tooltip)
                    setOnClickListener { downloadResult(item) }
                }
                return row.root
            }
        }
        val list = object : ListView(context) {
            var observeTouch: ((MotionEvent) -> Unit)? = null

            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                observeTouch?.invoke(event)
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            adapter = rows
            setItemsCanFocus(true)
            visibility = View.GONE
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (playbackDownload == null) R.string.jian_browser_sniffer else R.string.jian_playback_download)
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
        var quickAction: Job? = null
        var quickPending = false
        var quickFeedback: Int? = null
        val snapshotLock = Mutex()
        val accessibility = context.getSystemService(AccessibilityManager::class.java)

        fun render(result: MediaSniffer.Snapshot?, loading: Boolean) {
            val media = result?.media.orEmpty().filter {
                playbackDownload == null || it.url == playbackDownload.url &&
                    (it.kind == MediaSniffer.Kind.Video || it.kind == MediaSniffer.Kind.HLS && downloaderAvailable)
            }
            val pieces = if (playbackDownload == null) result?.pieces.orEmpty() else emptyList()
            val next = media + if (expanded) pieces else emptyList()
            if (next != shown) {
                val preserveScroll = list.isInTouchMode || list.selectedItemPosition < 0
                val followTop = preserveScroll && accessibility?.isTouchExplorationEnabled != true &&
                    shown.isNotEmpty() && next.isNotEmpty() && !next.first().sameResource(shown.first()) &&
                    !list.canScrollVertically(-1)
                val anchorIndex = if (preserveScroll) list.firstVisiblePosition else list.selectedItemPosition
                val anchor = shown.getOrNull(anchorIndex)
                val top = list.getChildAt(anchorIndex - list.firstVisiblePosition)?.top
                shown = next
                rows.setNotifyOnChange(false)
                rows.clear()
                rows.addAll(next)
                rows.notifyDataSetChanged()
                val nextIndex = anchor?.let { previous -> next.indexOfFirst { it.sameResource(previous) } } ?: -1
                if (followTop) {
                    list.setSelectionFromTop(0, 0)
                } else if (nextIndex >= 0 && nextIndex != anchorIndex) {
                    if (preserveScroll && top != null) list.setSelectionFromTop(nextIndex, top - list.paddingTop)
                    else list.setSelection(nextIndex)
                }
            }
            list.isVisible = next.isNotEmpty()
            val message = when {
                result?.protected == true -> context.getString(R.string.jian_sniffer_protected)
                quickFeedback != null -> context.getString(requireNotNull(quickFeedback))
                refreshFailed && result != null -> context.getString(R.string.jian_sniffer_refresh_failed)
                playbackDownload != null && result != null && media.isEmpty() -> context.getString(R.string.jian_playback_download_missing)
                result?.hasPlayback == true && media.isNotEmpty() && media.none { it.playing } ->
                    context.resources.getQuantityString(R.plurals.jian_sniffer_playing_other_results, media.size, media.size)
                media.isNotEmpty() -> context.resources.getQuantityString(R.plurals.jian_sniffer_results, media.size, media.size)
                result?.hasPlayback == true && pieces.isNotEmpty() -> context.getString(R.string.jian_sniffer_playing_only_segments)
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
            if (snapshot?.protected != true && (touchingList || listScrolling || quickPending || detail?.isShowing == true)) return
            render(snapshot, current()?.content?.loading == true)
        }

        suspend fun refreshSnapshot(): MediaSniffer.Snapshot? = snapshotLock.withLock {
            if (!dialog.isShowing || !MediaSniffer.matches(tab, current())) return@withLock null
            val result = sniffer.snapshot(tab, current, focusUrl = playbackDownload?.url)
            if (!dialog.isShowing || !MediaSniffer.matches(tab, current())) return@withLock null
            refreshFailed = result == null
            if (result != null) snapshot = result
            if (result?.protected == true) {
                quickFeedback = null
                detail?.dismiss()
            }
            renderLatest()
            result
        }

        render(null, true)
        segments.setOnClickListener {
            if (!quickPending) {
                quickFeedback = null
                expanded = !expanded
                renderLatest()
            }
        }
        val finishListTouch = Runnable {
            touchingList = false
            renderLatest()
        }
        list.observeTouch = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    list.removeCallbacks(finishListTouch)
                    touchingList = true
                }
                MotionEvent.ACTION_UP -> list.postOnAnimationDelayed(
                    finishListTouch, ViewConfiguration.getPressedStateDuration().toLong(),
                )
                MotionEvent.ACTION_CANCEL -> list.post(finishListTouch)
            }
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                listScrolling = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                if (!listScrolling) view.post { renderLatest() }
            }

            override fun onScroll(view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) = Unit
        })
        fun isCurrentResult(item: MediaSniffer.Candidate) = MediaSniffer.matches(tab, current()) &&
            snapshot?.contains(item) == true && shown.any { it.sameResource(item) }

        suspend fun recheck(item: MediaSniffer.Candidate, allowPieces: Boolean, changed: Int): Int? {
            val latest = refreshSnapshot()
            return when {
                !MediaSniffer.matches(tab, current()) -> changed
                latest == null -> R.string.jian_sniffer_check_failed
                !latest.contains(item, allowPieces) -> changed
                playbackDownload != null && !playbackDownload.stillSelected() -> changed
                else -> null
            }
        }

        fun runQuickAction(item: MediaSniffer.Candidate, failure: Int, action: () -> Boolean) {
            if (quickPending || !dialog.isShowing || detail?.isShowing == true) return
            if (!isCurrentResult(item)) {
                if (snapshot?.protected != true) {
                    quickFeedback = R.string.jian_sniffer_row_changed
                    status.setText(R.string.jian_sniffer_row_changed)
                }
                return
            }
            quickPending = true
            quickFeedback = R.string.jian_sniffer_download_checking
            status.setText(R.string.jian_sniffer_download_checking)
            quickAction = scope.launch {
                try {
                    val error = recheck(item, allowPieces = false, changed = R.string.jian_sniffer_row_changed)
                    if (!dialog.isShowing) return@launch
                    if (error == null && action()) return@launch
                    if (snapshot?.protected != true) {
                        quickFeedback = error ?: failure
                        status.setText(requireNotNull(quickFeedback))
                    }
                } finally {
                    quickPending = false
                    renderLatest()
                }
            }
        }
        fun playHls(url: String, item: MediaSniffer.Candidate): Boolean {
            val started = HlsPlaybackActivity.open(context, url, item.referrerUrl)
            if (started) dialog.dismiss()
            return started
        }
        fun confirmDownload(item: MediaSniffer.Candidate): Boolean {
            val url = JianDownloadHandoff.publicUrl(item.url, tab.content.private) ?: return false
            val hls = item.kind == MediaSniffer.Kind.HLS
            val type = if (hls) "application/vnd.apple.mpegurl" else item.contentType
            val download = DownloadState(url = url, sessionId = tab.id, contentType = type,
                fileName = DownloadNames.suggestion(url, item.fileName, tab.content.title, type, hls),
                referrerUrl = item.referrerUrl,
                directoryPath = context.components.downloadFileUtils.currentDownloadLocation)
            detail?.dismiss()
            var submitting = false
            fun submit(named: DownloadState, prompt: AlertDialog, handoff: Boolean) {
                if (submitting) return
                submitting = true
                scope.launch {
                    val checked = recheck(item, false, R.string.jian_sniffer_row_changed)
                    if (!prompt.isShowing) return@launch
                    if (checked == null) {
                        if (handoff) {
                            if (JianDownloadHandoff.launch(context, named.url, tab.content.private,
                                    named.fileName, type, named.referrerUrl)) dialog.dismiss()
                            else Toast.makeText(context, R.string.jian_sniffer_download_failed, Toast.LENGTH_SHORT).show()
                        } else {
                            context.components.store.dispatch(DownloadAction.AddDownloadAction(named))
                            completeLocalDownload(context, dialog)
                        }
                    } else Toast.makeText(context, checked, Toast.LENGTH_SHORT).show()
                    prompt.dismiss()
                }
            }
            val confirmation = showDownloadConfirmation(context, download,
                valid = { dialog.isShowing && isCurrentResult(item) },
                local = if (localDownloadUrl(context, item, tab.content.private) == null) null else { named, prompt ->
                    submit(named, prompt, false)
                },
                host = if (!downloaderAvailable) null else { named, prompt ->
                    submit(named, prompt, true)
                })
            detail = confirmation
            confirmation.setOnDismissListener { if (detail === confirmation) { detail = null; renderLatest() } }
            return true
        }
        playResult = quickPlay@{ item ->
            val url = hlsPlaybackUrl(item) ?: return@quickPlay
            runQuickAction(item, R.string.jian_hls_play_failed) { playHls(url, item) }
        }
        downloadResult = quickDownload@{ item ->
            val hlsUrl = hlsQuickDownloadUrl(item)
            if (hlsUrl != null) {
                runQuickAction(item, R.string.jian_sniffer_download_failed) { confirmDownload(item) }
            } else if (playbackDownload == null) {
                localDownloadUrl(context, item, tab.content.private) ?: return@quickDownload
                runQuickAction(item, R.string.jian_sniffer_local_failed) { confirmDownload(item) }
            }
        }
        openResult = showDetails@{ item ->
            if (quickPending || !isCurrentResult(item)) return@showDetails
            quickFeedback = null
            val uri = Uri.parse(item.url)
            val publicUrl = JianDownloadHandoff.publicUrl(item.url, privateMode = tab.content.private)
            val canSave = localDownloadUrl(context, item, tab.content.private) != null
            val canHandoff = publicUrl != null && downloaderAvailable &&
                (item.kind in directKinds || item.kind == MediaSniffer.Kind.HLS)
            val body = LayoutInflater.from(context).inflate(R.layout.dialog_jian_sniffer_detail, null, false)
            body.findViewById<TextView>(R.id.sniffer_detail_source).text = metadata(context, item, uri)
            body.findViewById<TextView>(R.id.sniffer_detail_address).text = item.url
            body.findViewById<TextView>(R.id.sniffer_detail_hint).apply {
                val hint = when {
                    !canSave && !canHandoff -> R.string.jian_sniffer_copy_only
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
                    val resultError = recheck(item, allowPieces, R.string.jian_sniffer_result_changed)
                    if (!resultDialog.isShowing) return@launch
                    val error = resultError ?: if (!action()) failure else return@launch
                    actions.forEach { it.isEnabled = true }
                    showActionStatus(error)
                }
            }

            fun runDownload(handoff: Boolean) {
                val url = publicUrl ?: return
                val failure = if (handoff) R.string.jian_sniffer_download_failed else R.string.jian_sniffer_local_failed
                runCheckedAction(allowPieces = false, failure = failure) {
                    confirmDownload(item)
                }
            }
            hlsPlaybackUrl(item)?.let { url ->
                addAction(R.string.jian_sniffer_play_hls) {
                    runCheckedAction(allowPieces = false, failure = R.string.jian_hls_play_failed) { playHls(url, item) }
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
            var needsConfirmation = playbackDownload != null
            while (dialog.isShowing && MediaSniffer.matches(tab, current())) {
                refreshSnapshot()
                if (!MediaSniffer.matches(tab, current())) break
                if (needsConfirmation && dialog.isShowing && shown.isNotEmpty()) {
                    needsConfirmation = false
                    openResult(shown.first())
                }
                delay(1350)
            }
            if (dialog.isShowing) dialog.dismiss()
        }
        dialog.setOnDismissListener {
            list.removeCallbacks(finishListTouch)
            scanner.cancel()
            quickAction?.cancel()
            detail?.dismiss()
        }
        return dialog
    }

    private val directKinds = setOf(MediaSniffer.Kind.Video, MediaSniffer.Kind.Audio)

    private fun localDownloadUrl(context: Context, item: MediaSniffer.Candidate, privateMode: Boolean): String? =
        if (item.kind in directKinds && canSaveLocally(context)) JianDownloadHandoff.publicUrl(item.url, privateMode) else null

    private fun completeLocalDownload(context: Context, dialog: AlertDialog) {
        dialog.dismiss()
        Toast.makeText(context, R.string.jian_sniffer_download_queued, Toast.LENGTH_SHORT).show()
    }

    private fun canSaveLocally(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun MediaSniffer.Candidate.sameResource(other: MediaSniffer.Candidate) =
        url == other.url && kind == other.kind

    private fun MediaSniffer.Snapshot.contains(item: MediaSniffer.Candidate, allowPieces: Boolean = true) =
        !protected && (media.any { it.sameResource(item) } || allowPieces && pieces.any { it.sameResource(item) })

    private fun title(context: Context, item: MediaSniffer.Candidate, uri: Uri): String =
        (item.fileName ?: uri.lastPathSegment).orEmpty().filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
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
