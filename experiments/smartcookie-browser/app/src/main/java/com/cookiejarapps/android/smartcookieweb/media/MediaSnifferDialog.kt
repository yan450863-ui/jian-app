package com.cookiejarapps.android.smartcookieweb.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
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
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity
import com.cookiejarapps.android.smartcookieweb.downloads.showDownloadConfirmation
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mozilla.components.browser.state.state.TabSessionState
import com.google.android.material.R as MaterialResources

internal object MediaSnifferDialog {
    data class PlaybackDownload(val url: String, val stillSelected: suspend () -> Boolean)

    fun show(
        context: Context,
        scope: CoroutineScope,
        sniffer: MediaSniffer,
        tab: TabSessionState,
        playbackDownload: PlaybackDownload? = null,
        webControls: (() -> Unit)? = null,
        current: () -> TabSessionState?,
    ): BottomSheetDialog {
        fun dp(value: Int) = JianChromeStyle.dp(context, value)
        val status = TextView(context).apply {
            textSize = 14f
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setTextColor(context.getColor(R.color.jian_browser_muted))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setText(R.string.jian_sniffer_scanning)
        }
        fun canPreview(item: MediaSniffer.Candidate) = item.kind in videoKinds &&
            JianDownloadHandoff.publicUrl(item.url, tab.content.private) != null

        val streams = mutableMapOf<String, Map<Int, String>>()
        val info = mutableMapOf<String, StreamQuality.Info>()
        val selected = mutableMapOf<String, Int>()
        val preference = defaultQuality(context)
        fun height(url: String) = selected[url] ?: streams[url]?.keys?.toList()?.resolveQuality(preference) ?: preference
        fun summary(item: MediaSniffer.Candidate, uri: Uri): String {
            val video = info[item.url]
            val hls = item.kind == MediaSniffer.Kind.HLS
            val chosen = height(item.url).takeIf { it > 0 && streams[item.url]?.containsKey(it) == true }
            val resolution = chosen ?: video?.options?.keys?.firstOrNull() ?: item.height
            val seconds = video?.seconds?.takeIf { it > 0 } ?: item.seconds
            val rate = video?.rates?.get(resolution) ?: 0L
            val details = buildList {
                if (resolution > 0) add(if (chosen == null && video != null && video.options.size > 1) "最高${resolution}p" else "${resolution}p")
                if (video?.live == true) add("直播") else {
                    if (seconds > 0) add(android.text.format.DateUtils.formatElapsedTime(seconds))
                    if (hls && seconds > 0 && rate > 0) add("约" + android.text.format.Formatter.formatShortFileSize(context, rate / 8 * seconds))
                    if (!hls && item.kind != MediaSniffer.Kind.DASH && item.bytes > 0) add(android.text.format.Formatter.formatShortFileSize(context, item.bytes))
                }
            }
            return if (details.isEmpty()) metadata(context, item, uri) else details.joinToString(" · ") + "\n" + metadata(context, item, uri)
        }
        lateinit var choose: (MediaSniffer.Candidate) -> Unit
        lateinit var openResult: (MediaSniffer.Candidate) -> Unit
        lateinit var playResult: (MediaSniffer.Candidate) -> Unit
        lateinit var downloadResult: (MediaSniffer.Candidate) -> Unit
        val rows = object : ArrayAdapter<MediaSniffer.Candidate>(context, 0) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView?.let(JianSnifferResultRowBinding::bind)
                    ?: JianSnifferResultRowBinding.inflate(LayoutInflater.from(context), parent, false).apply {
                        snifferResultDetails.setBackgroundColor(0)
                        snifferResultDetails.isFocusable = true
                        snifferResultPlay.tile(0xffeef3f8.toInt(), 24)
                        snifferResultPlay.imageTintList = android.content.res.ColorStateList.valueOf(VIOLET)
                        snifferResultPlay.isFocusable = true
                        snifferResultDownload.background = JianChromeStyle.background(context, 24)
                        snifferResultDownload.isFocusable = true
                    }
                val item = requireNotNull(getItem(position))
                val uri = Uri.parse(item.url)
                val title = title(context, item, uri)
                val source = summary(item, uri)
                val canPlay = canPreview(item)
                row.snifferResultQuality.apply {
                    isVisible = streams[item.url].orEmpty().size > 1
                    val value = height(item.url)
                    text = if (value > 0) "${value}p ▾" else "自动 ▾"
                    contentDescription = "清晰度，$text"
                    setOnClickListener { choose(item) }
                }
                row.snifferResultTitle.setTextColor(if (item.playing) OCEAN else context.getColor(R.color.jian_browser_ink))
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
                    isVisible = localDownloadUrl(context, item, tab.content.private) != null
                    contentDescription = context.getString(R.string.jian_sniffer_download_named, title)
                    tooltipText = context.getString(R.string.jian_media_download)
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
            divider = android.graphics.drawable.ColorDrawable(context.getColor(R.color.jian_browser_menu_divider))
            dividerHeight = dp(1)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            adapter = rows
            setItemsCanFocus(true)
            visibility = View.GONE
        }
        val dialog = object : BottomSheetDialog(context) {
            private var downX = 0f
            private var downY = 0f
            private var canPull = false
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        val bounds = android.graphics.Rect()
                        canPull = !list.getGlobalVisibleRect(bounds) || !bounds.contains(downX.toInt(), downY.toInt()) || !list.canScrollVertically(-1)
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> canPull = false
                    MotionEvent.ACTION_MOVE -> if (canPull && event.rawY - downY > dp(64) &&
                        event.rawY - downY > kotlin.math.abs(event.rawX - downX) * 1.5f) {
                        canPull = false
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        dismiss()
                        return true
                    }
                }
                return super.dispatchTouchEvent(event)
            }
        }
        val header = LinearLayout(context).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(8), 0)
            addView(TextView(context).apply {
                setText(if (playbackDownload == null) R.string.jian_browser_sniffer else R.string.jian_playback_download)
                textSize = 18f
                setTextColor(context.getColor(R.color.jian_browser_ink))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(JianChromeStyle.icon(context, R.drawable.jian_chrome_download,
                context.getString(R.string.jian_browser_downloads)) {
                dialog.dismiss()
                JianDownloadsActivity.open(context, false)
            })
            addView(JianChromeStyle.icon(context, R.drawable.ic_round_close,
                context.getString(R.string.jian_sniffer_close)) { dialog.dismiss() })
        }
        val segments = MaterialButton(context, null, MaterialResources.attr.materialButtonOutlinedStyle).apply { mediaStyle() }
        val actions = LinearLayout(context).apply {
            setPadding(dp(12), dp(4), dp(12), dp(12))
            webControls?.let { open ->
                addView(MaterialButton(context, null, MaterialResources.attr.materialButtonTonalStyle).apply {
                    mediaStyle()
                    setText(R.string.jian_video_controls)
                    setOnClickListener { dialog.dismiss(); open() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(segments)
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tile(SKY, 26)
            addView(View(context).apply { tile(0xffc7d3e3.toInt()) }, LinearLayout.LayoutParams(dp(44), dp(4)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            })
            addView(header)
            addView(status)
            addView(list, LinearLayout.LayoutParams(-1, -2, 1f))
            addView(actions)
        }
        dialog.setContentView(layout)
        dialog.behavior.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.show()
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
            val all = result?.media.orEmpty().filter {
                playbackDownload == null || it.url == playbackDownload.url &&
                    it.kind in videoKinds
            }
            val children = all.flatMap { streams[it.url].orEmpty().values }.toSet()
            val visible = all.filter { it.url !in children || !streams[it.url].isNullOrEmpty() }
            val media = visible.filter { it.kind in videoKinds }.sortedByDescending { it.playing }
                .ifEmpty { visible }
            val pieces = if (playbackDownload == null) (visible - media.toSet()) + result?.pieces.orEmpty() else emptyList()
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

        var qualityChanged = false
        fun renderLatest() {
            if (!dialog.isShowing) return
            if (snapshot?.protected != true && (touchingList || listScrolling || quickPending || detail?.isShowing == true)) return
            render(snapshot, current()?.content?.loading == true)
            if (qualityChanged) {
                rows.notifyDataSetChanged()
                qualityChanged = false
            }
        }

        val probes = mutableListOf<Job>()
        val slots = kotlinx.coroutines.sync.Semaphore(2)
        fun probe(result: MediaSniffer.Snapshot) {
            for (item in result.media) {
                if (streams.size >= 16 || item.kind != MediaSniffer.Kind.HLS || !canPreview(item) || item.url in streams) continue
                streams[item.url] = emptyMap()
                probes += scope.launch {
                    slots.acquire()
                    val resultInfo = try { StreamQuality.inspect(item) } finally { slots.release() }
                    if (dialog.isShowing && MediaSniffer.matches(tab, current()) && snapshot?.protected == false) {
                        streams[item.url] = resultInfo.options
                        info[item.url] = resultInfo
                        qualityChanged = true
                        renderLatest()
                    }
                }
            }
        }
        suspend fun refreshSnapshot(): MediaSniffer.Snapshot? = snapshotLock.withLock {
            if (!dialog.isShowing || !MediaSniffer.matches(tab, current())) return@withLock null
            val result = sniffer.snapshot(tab, current, focusUrl = playbackDownload?.url)
            if (!dialog.isShowing || !MediaSniffer.matches(tab, current())) return@withLock null
            refreshFailed = result == null
            if (result != null) snapshot = result
            if (result != null && !result.protected) probe(result)
            if (result?.protected == true) {
                probes.forEach { it.cancel() }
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

        fun runQuickAction(item: MediaSniffer.Candidate, failure: Int, action: suspend () -> Boolean) {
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
        suspend fun preview(item: MediaSniffer.Candidate): Boolean {
            if (!canPreview(item)) return false
            val target = sniffer.playbackChoices(tab, current)?.players?.firstOrNull { it.video }
            val resolved = target?.let { sniffer.playback(tab, current, it, "downloadSource") }
            val matched = resolved?.player?.takeIf { resolved.downloadUrl == item.url && resolved.error == null }
            if (!dialog.isShowing || !isCurrentResult(item)) return false
            if (matched?.playing == true) sniffer.playback(tab, current, matched, "pause")
            if (!dialog.isShowing || !isCurrentResult(item)) return false
            val at = matched?.position?.takeIf { it < (matched.duration ?: 0.0) } ?: 0.0
            val started = HlsPlaybackActivity.open(context, item, tab.content.title, (at * 1000).toLong(), shown.filter(::canPreview), selected[item.url] ?: preference)
            if (started) dialog.dismiss()
            return started
        }
        choose = { item ->
            val options = listOf(0) + streams[item.url].orEmpty().keys
            if (isCurrentResult(item) && !quickPending && options.size > 2) {
                detail = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_playback_quality)
                    .setSingleChoiceItems(options.map { if (it == 0) "自动" else "${it}p" }.toTypedArray(), options.indexOf(height(item.url))) { picker, index ->
                        if (isCurrentResult(item)) selected[item.url] = options[index]
                        picker.dismiss()
                        rows.notifyDataSetChanged()
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        fun confirmDownload(item: MediaSniffer.Candidate): Boolean {
            localDownloadUrl(context, item, tab.content.private) ?: return false
            val download = MediaDownloads.proposal(context, item, tab.content.title, tab.id)
            detail?.dismiss()
            var submitting = false
            val chosen = selected[item.url] ?: 0
            val quality = com.cookiejarapps.android.smartcookieweb.downloads.DownloadQuality(streams[item.url].orEmpty(), chosen)
            val confirmation = showDownloadConfirmation(context, download,
                quality = quality,
                valid = { dialog.isShowing && isCurrentResult(item) },
                local = { named, prompt ->
                    if (!submitting) {
                        submitting = true
                        scope.launch {
                            val error = recheck(item, false, R.string.jian_sniffer_row_changed)
                            if (!prompt.isShowing) return@launch
                            if (error == null) {
                                MediaDownloads.enqueue(context, named, item.kind, quality.variant)
                                dialog.dismiss()
                            } else Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                            prompt.dismiss()
                        }
                    }
                }, host = null)
            detail = confirmation
            confirmation.setOnDismissListener { if (detail === confirmation) { detail = null; renderLatest() } }
            return true
        }
        playResult = { item -> runQuickAction(item, R.string.jian_hls_play_failed) { preview(item) } }
        downloadResult = { item -> runQuickAction(item, R.string.jian_sniffer_local_failed) { confirmDownload(item) } }
        openResult = showDetails@{ item ->
            if (quickPending || !isCurrentResult(item)) return@showDetails
            quickFeedback = null
            val uri = Uri.parse(item.url)
            val canSave = localDownloadUrl(context, item, tab.content.private) != null
            val body = LayoutInflater.from(context).inflate(R.layout.dialog_jian_sniffer_detail, null, false)
            body.findViewById<TextView>(R.id.sniffer_detail_source).text = summary(item, uri)
            body.findViewById<TextView>(R.id.sniffer_detail_address).text = item.url
            body.findViewById<TextView>(R.id.sniffer_detail_hint).apply {
                val hint = when {
                    !canSave -> R.string.jian_sniffer_copy_only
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

            fun runCheckedAction(allowPieces: Boolean, failure: Int, action: suspend () -> Boolean) {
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

            if (canPreview(item)) addAction(R.string.jian_sniffer_play_hls) {
                runCheckedAction(false, R.string.jian_hls_play_failed) { preview(item) }
            }
            if (canSave) addAction(R.string.jian_media_download) {
                runCheckedAction(false, R.string.jian_sniffer_local_failed) { confirmDownload(item) }
            }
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
                    downloadResult(shown.first())
                }
                delay(1350)
            }
            if (dialog.isShowing) dialog.dismiss()
        }
        dialog.setOnDismissListener {
            list.removeCallbacks(finishListTouch)
            scanner.cancel()
            probes.forEach { it.cancel() }
            quickAction?.cancel()
            detail?.dismiss()
        }
        return dialog
    }

    private val videoKinds = setOf(MediaSniffer.Kind.Video, MediaSniffer.Kind.HLS)

    private fun localDownloadUrl(context: Context, item: MediaSniffer.Candidate, privateMode: Boolean): String? =
        if ((item.kind in videoKinds || item.kind == MediaSniffer.Kind.Audio) && MediaDownloads.canSave(context))
            JianDownloadHandoff.publicUrl(item.url, privateMode) else null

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
