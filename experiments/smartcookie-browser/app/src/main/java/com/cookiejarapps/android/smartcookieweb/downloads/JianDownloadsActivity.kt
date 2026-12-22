package com.cookiejarapps.android.smartcookieweb.downloads

import com.cookiejarapps.android.smartcookieweb.media.tile
import com.cookiejarapps.android.smartcookieweb.media.SKY
import com.cookiejarapps.android.smartcookieweb.media.OCEAN
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.app.DownloadManager.EXTRA_DOWNLOAD_ID
import android.graphics.Typeface
import android.os.Bundle
import android.os.Parcelable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.media.MediaDownloads
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.state.content.DownloadState.Status
import mozilla.components.feature.downloads.INTENT_EXTRA_DOWNLOAD_ID
import com.cookiejarapps.android.smartcookieweb.downloads.ac.JianFetchDownloadService
import com.cookiejarapps.android.smartcookieweb.downloads.ac.canCancelFromQueue
import com.cookiejarapps.android.smartcookieweb.downloads.ac.isHttpTransfer
import mozilla.components.lib.state.ext.flowScoped
import mozilla.components.ui.icons.R as Icons

internal class JianDownloadsActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var empty: TextView
    private lateinit var list: RecyclerView
    private lateinit var rows: DownloadRows
    private val privateMode by lazy { intent.getBooleanExtra(EXTRA_PRIVATE, false) }
    private val pendingRequests = MutableStateFlow<Map<String, TransferRequest>>(emptyMap())
    private val renamingIds = MutableStateFlow<Set<String>>(emptySet())
    private val searchState = MutableStateFlow(DownloadSearch())
    private var restoredScroll: Parcelable? = null
    private var shownQuery = ""
    private var scope: CoroutineScope? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (privateMode) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SKY)
        }
        val tone = if (privateMode) JianChromeStyle.Tone.Private else JianChromeStyle.Tone.Download
        val savedQuery = if (privateMode) null else savedInstanceState?.getString(SEARCH_QUERY)
        root.addView(createHeading(tone, savedQuery))
        addFilters(listOf("全部", "下载中", "已完成"), false)
        addFilters(listOf("视频", "音频", "文档", "图片"), true)

        val content = FrameLayout(this)
        rows = DownloadRows()
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = rows
            itemAnimator = null
            setPaddingRelative(dp(8), dp(4), dp(8), dp(12))
            clipToPadding = false
        }
        content.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        empty = label(16, R.color.jian_browser_muted).apply {
            text = getString(R.string.jian_downloads_empty)
            gravity = Gravity.CENTER
            val badge = JianChromeStyle.badge(context, Icons.drawable.mozac_ic_download_24, JianChromeStyle.Tone.Download, true, false)
            setCompoundDrawables(null, badge, null, null)
            compoundDrawablePadding = dp(12)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            isVisible = false
        }
        content.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun category(name: String?): Int = when (name.orEmpty().substringAfterLast('.', "").lowercase()) {
        "mp4", "mkv", "mov", "webm", "avi", "m4v", "ts", "m3u8" -> 1
        "mp3", "aac", "flac", "wav", "m4a", "ogg" -> 2
        "pdf", "doc", "docx", "xls", "xlsx", "txt", "ppt", "pptx", "epub" -> 3
        "jpg", "jpeg", "png", "gif", "webp", "heic", "avif" -> 4
        else -> 0
    }


    private fun addFilters(labels: List<String>, types: Boolean) {
        val bar = LinearLayout(this)
        fun select(value: Int) {
            for (i in labels.indices) {
                val index = if (types) i + 1 else i
                val button = bar.getChildAt(i) as TextView
                button.isSelected = index == value
                button.setTextColor(if (button.isSelected) OCEAN else getColor(R.color.jian_browser_muted))
                button.setTypeface(null, if (button.isSelected) Typeface.BOLD else Typeface.NORMAL)
                if (types) button.tile(if (button.isSelected) getColor(R.color.jian_browser_selected) else 0, 20)
                else button.background = android.graphics.drawable.LayerDrawable(arrayOf(
                    android.graphics.drawable.ColorDrawable(if (button.isSelected) OCEAN else getColor(R.color.jian_browser_menu_divider))
                )).apply {
                    setLayerHeight(0, dp(if (button.isSelected) 2 else 1))
                    setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                }
            }
        }
        labels.forEachIndexed { i, title ->
            bar.addView(label(14, R.color.jian_browser_ink).apply {
                text = title
                gravity = Gravity.CENTER
                setOnClickListener {
                    val old = searchState.value
                    val value = if (!types) i else if (old.type == i + 1) 0 else i + 1
                    select(value)
                    searchState.value = if (types) old.copy(type = value) else old.copy(tab = value)
                    list.scrollToPosition(0)
                }
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        select(0)
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(13), dp(6), dp(13), 0) })
    }

    private fun createHeading(tone: JianChromeStyle.Tone, savedQuery: String?): View {
        val heading = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPaddingRelative(dp(4), dp(4), dp(8), dp(4))
        }
        val title = label(18, R.color.jian_browser_ink).apply {
            setText(if (privateMode) R.string.jian_downloads_private else R.string.jian_browser_downloads)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val icon = if (privateMode) Icons.drawable.mozac_ic_private_mode_24 else Icons.drawable.mozac_ic_download_24
            setCompoundDrawablesRelative(JianChromeStyle.badge(context, icon, tone, true, true), null, null, null)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(10)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            minimumHeight = dp(48)
            hint = getString(if (privateMode) R.string.jian_downloads_private_search_hint else R.string.jian_downloads_search_hint)
            textSize = 16f
            setTextColor(getColor(R.color.jian_browser_ink))
            setHintTextColor(getColor(R.color.jian_browser_muted))
            background = JianChromeStyle.background(context, tone = tone)
            setPaddingRelative(dp(12), dp(4), dp(12), dp(4))
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(InputFilter.LengthFilter(160))
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                (if (privateMode) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
            setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                WindowCompat.getInsetsController(window, this).hide(WindowInsetsCompat.Type.ime())
                true
            }
            setText(savedQuery.orEmpty())
        }
        val back = JianChromeStyle.icon(this, Icons.drawable.mozac_ic_back_24, getString(R.string.jian_browser_back)) {}
        val search = JianChromeStyle.icon(this, Icons.drawable.mozac_ic_search_24,
            getString(R.string.jian_downloads_search), tone) {}
        val clear = JianChromeStyle.icon(this, Icons.drawable.mozac_ic_cross_24,
            getString(R.string.jian_downloads_clear_search)) {
            input.requestFocus()
            input.text.clear()
        }
        fun showSearch(show: Boolean) {
            searchState.value = searchState.value.copy(show, if (show) input.text.toString() else "")
            title.isVisible = !show
            search.isVisible = !show
            input.isVisible = show
            clear.visibility = if (!show) View.GONE else if (input.text.isEmpty()) View.INVISIBLE else View.VISIBLE
            val backLabel = getString(if (show) R.string.jian_downloads_close_search else R.string.jian_browser_back)
            back.contentDescription = backLabel
            back.tooltipText = backLabel
        }
        fun goBack() {
            if (!searchState.value.active) {
                finish()
                return
            }
            WindowCompat.getInsetsController(window, input).hide(WindowInsetsCompat.Type.ime())
            input.clearFocus()
            showSearch(false)
            input.text.clear()
            search.requestFocus()
        }
        back.setOnClickListener { goBack() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        search.setOnClickListener {
            restoredScroll = list.layoutManager?.onSaveInstanceState()
            showSearch(true)
            if (input.requestFocus()) WindowCompat.getInsetsController(window, input).show(WindowInsetsCompat.Type.ime())
        }
        heading.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        heading.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heading.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heading.addView(search, LinearLayout.LayoutParams(dp(48), dp(48)))
        heading.addView(clear, LinearLayout.LayoutParams(dp(48), dp(48)))
        showSearch(savedQuery != null)
        input.doAfterTextChanged { text ->
            if (searchState.value.active) {
                clear.visibility = if (text.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
                searchState.value = searchState.value.copy(active = true, query = text.toString())
            }
        }
        return heading
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val search = searchState.value
        if (search.active && !privateMode) outState.putString(SEARCH_QUERY, search.query)
    }

    override fun onStart() {
        super.onStart()
        scope = components.store.flowScoped(dispatcher = Dispatchers.Main) { flow ->
            val queue = flow.map { state ->
                val downloads = state.downloads.values.filter { it.private == privateMode }
                val sources = duplicateDownloadSources(downloads)
                downloads
                    .sortedWith(compareByDescending<DownloadState> { it.createdTime }.thenBy { it.id })
                    .map {
                        DownloadRow(it.id, it.fileName, it.currentBytesCopied, it.contentLength, it.status,
                            it.isHttpTransfer(), created = it.createdTime, source = sources[it.id], failure = DownloadFailures.get(this@JianDownloadsActivity).reason(it),
                            merging = it.status == Status.DOWNLOADING && it.contentLength != null &&
                                it.currentBytesCopied == it.contentLength && MediaDownloads.marker(this@JianDownloadsActivity, it)?.startsWith("hls\n") == true)
                    }
            }.distinctUntilChanged()
            combine(queue, pendingRequests, searchState, renamingIds) { downloads, pending, search, renaming ->
                val matches = downloadFilenameFilter(search.query)
                search to downloads.asSequence()
                    .filter { matches(displayName(it.name)) && (search.type == 0 || category(it.name) == search.type) &&
                        when (search.tab) {
                            1 -> sectionFor(it.status) == QueueSection.Pending
                            2 -> it.status == Status.COMPLETED
                            else -> true
                        }
                    }
                    .map { row ->
                        val request = pending[row.id]?.kind?.takeIf { it.accepts(row.status) }
                        row.copy(requested = request, renaming = row.id in renaming)
                    }.toList()
            }.collect { (search, downloads) ->
                val pending = pendingRequests.value
                pendingRequests.value = pending.filter { (id, request) ->
                    currentDownload(id)?.status?.let(request.kind::accepts) == true
                }
                val sections = downloads.groupBy { sectionFor(it.status) }
                rows.submitList(buildList {
                    for (section in QueueSection.entries) {
                        val tasks = sections[section] ?: continue
                        if (section == QueueSection.Finished) {
                            val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                            tasks.groupBy { date.format(java.util.Date(it.created)) }.forEach { (day, group) ->
                                add(SectionRow(section, day))
                                addAll(group)
                            }
                        } else {
                            add(SectionRow(section))
                            addAll(tasks)
                        }
                    }
                }) {
                    if (search != searchState.value) return@submitList
                    empty.setText(if (search.query.isBlank() && search.tab == 0 && search.type == 0) R.string.jian_downloads_empty else R.string.jian_downloads_no_results)
                    empty.isVisible = downloads.isEmpty()
                    list.isVisible = downloads.isNotEmpty()
                    val scroll = restoredScroll
                    if (!search.active && scroll != null) {
                        restoredScroll = null
                        if (downloads.isNotEmpty()) list.layoutManager?.onRestoreInstanceState(scroll)
                    } else if (shownQuery != search.query && downloads.isNotEmpty()) {
                        list.scrollToPosition(0)
                    }
                    shownQuery = search.query
                }
            }
        }
    }

    override fun onStop() {
        scope?.cancel()
        scope = null
        super.onStop()
    }

    private fun showTaskMenu(anchor: View, id: String) {
        val task = currentDownload(id) ?: return
        if (id in pendingRequests.value || id in renamingIds.value) return
        val popup = PopupMenu(this, anchor)
        if (task.status == Status.COMPLETED && task.fileName != null) {
            popup.menu.add(R.string.jian_download_rename).setOnMenuItemClickListener { showRename(id); true }
        }
        if (task.isHttpTransfer() && task.status.canCancelFromQueue()) {
            popup.menu.add(R.string.jian_downloads_cancel_transfer).setOnMenuItemClickListener {
                confirmCancel(id)
                true
            }
        } else if (task.status in REMOVABLE) {
            popup.menu.add(R.string.jian_downloads_remove_record).setOnMenuItemClickListener {
                if (id !in pendingRequests.value && currentDownload(id)?.status in REMOVABLE) {
                    components.downloadsUseCases.removeDownload(id, removeFromDisk = false)
                }
                true
            }
        } else return
        popup.show()
    }

    private fun showRename(id: String) {
        val task = currentDownload(id)?.takeIf { it.status == Status.COMPLETED } ?: return
        val old = task.fileName ?: return
        val field = androidx.appcompat.widget.AppCompatEditText(this).apply {
            setSingleLine(true)
            setText(old)
            setSelection(0, old.lastIndexOf('.').takeIf { it > 0 } ?: old.length)
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                if (privateMode) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
            doAfterTextChanged { error = null }
        }
        val body = FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(field, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.jian_download_rename).setView(body)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null).create()
        if (privateMode) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        fun submit() {
            if (id in renamingIds.value) return
            if (DownloadNames.edited(field.text.toString(), old) == null) {
                field.error = getString(R.string.jian_download_name_invalid)
                return
            }
            val requested = field.text.toString()
            renamingIds.value += id
            field.isEnabled = false
            dialog.setCancelable(false)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
            lifecycleScope.launch {
                try {
                    val result = DownloadRenamer.rename(applicationContext, components.store, components.downloadFileUtils,
                        task, requested)
                    if (isFinishing || isDestroyed) return@launch
                    if (result == DownloadRenameResult.Done) dialog.dismiss()
                    else field.error = getString(when (result) {
                        DownloadRenameResult.Invalid -> R.string.jian_download_name_invalid
                        DownloadRenameResult.Missing -> R.string.jian_downloads_missing
                        DownloadRenameResult.Exists -> R.string.jian_download_name_exists
                        else -> R.string.jian_download_rename_failed
                    })
                } finally {
                    renamingIds.value -= id
                    field.isEnabled = true
                    dialog.setCancelable(true)
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
    }

    private fun confirmCancel(id: String) {
        val task = currentDownload(id)?.takeIf { it.isHttpTransfer() && it.status.canCancelFromQueue() } ?: return
        if (id in pendingRequests.value) return
        val source = downloadSourceHost(task.url)?.let { getString(R.string.jian_download_confirm_source, displayHost(it)) }
        val confirmation = getString(R.string.jian_downloads_cancel_message, displayName(task.fileName))
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.jian_downloads_cancel_transfer)
            .setMessage(listOfNotNull(source, confirmation).joinToString("\n"))
            .setNegativeButton(R.string.jian_downloads_keep_transfer, null)
            .setPositiveButton(R.string.jian_downloads_cancel_transfer) { _, _ ->
                requestTransfer(id, RequestKind.Cancel)
            }
            .create()
        if (privateMode) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }

    private fun currentDownload(id: String): DownloadState? =
        components.store.state.downloads[id]?.takeIf { it.private == privateMode }

    private fun requestTransfer(id: String, kind: RequestKind) {
        if (id in pendingRequests.value) return
        val download = currentDownload(id)?.takeIf { it.isHttpTransfer() && kind.accepts(it.status) }
        if (download == null) {
            if (kind == RequestKind.Cancel) Snackbar.make(root, kind.unavailable, Snackbar.LENGTH_LONG).show()
            return
        }
        val requested = try {
            if (kind == RequestKind.Pause) {
                sendBroadcast(Intent(kind.action).setPackage(packageName).putExtra(INTENT_EXTRA_DOWNLOAD_ID, download.id))
                true
            } else {
                startService(Intent(this, DownloadService::class.java)
                    .setAction(kind.action).putExtra(EXTRA_DOWNLOAD_ID, download.id)) != null
            }
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!requested) {
            Snackbar.make(root, kind.unavailable, Snackbar.LENGTH_LONG).show()
            return
        }
        val request = TransferRequest(kind)
        pendingRequests.value = pendingRequests.value + (id to request)
        if (kind == RequestKind.Retry || kind == RequestKind.Cancel) {
            Snackbar.make(root, kind.feedback, Snackbar.LENGTH_SHORT).show()
        }
        lifecycleScope.launch {
            delay(3_000)
            if (pendingRequests.value[id] !== request) return@launch
            pendingRequests.value = pendingRequests.value - id
            val status = currentDownload(id)?.status ?: return@launch
            if (!kind.accepts(status)) return@launch
            val timeout = when (kind) {
                RequestKind.Cancel -> R.string.jian_downloads_cancel_timeout
                RequestKind.Pause, RequestKind.Resume -> R.string.jian_downloads_transfer_timeout
                RequestKind.Retry -> return@launch
            }
            Snackbar.make(root, timeout, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun openDownload(id: String) {
        if (id in renamingIds.value) return
        val download = currentDownload(id)?.takeIf { it.status == Status.COMPLETED } ?: return
        try {
            val open = components.downloadFileUtils.createOpenFileIntent(
                download.fileName, download.directoryPath, download.contentType)
            if (open?.action == Intent.ACTION_VIEW && open.data?.scheme == "content") {
                startActivity(MediaDownloads.openIntent(this, download, open))
                return
            }
        } catch (_: ActivityNotFoundException) {
            Snackbar.make(root, R.string.jian_downloads_no_viewer, Snackbar.LENGTH_LONG).show()
            return
        } catch (_: SecurityException) {
            Snackbar.make(root, R.string.jian_downloads_no_access, Snackbar.LENGTH_LONG).show()
            return
        }
        Snackbar.make(root, R.string.jian_downloads_missing, Snackbar.LENGTH_LONG).show()
    }

    private fun label(size: Int, color: Int) = TextView(this).apply {
        textSize = size.toFloat()
        setTextColor(JianChromeStyle.color(context, color))
    }

    private fun displayName(name: String?) = name?.takeIf { it.isNotBlank() } ?: getString(R.string.jian_downloads_unnamed)

    private fun displayHost(host: String) = BidiFormatter.getInstance().unicodeWrap(host, TextDirectionHeuristicsCompat.LTR)

    private fun dp(value: Int) = JianChromeStyle.dp(this, value)

    private inner class RowView(val layout: LinearLayout) : RecyclerView.ViewHolder(layout) {
        val badge = label(12, R.color.jian_browser_ink).apply { gravity = Gravity.CENTER }
        var sampleId = ""
        var sampleTime = 0L
        var sampleBytes = 0L
        var rate = ""
        val name = label(15, R.color.jian_browser_ink).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val source = label(12, R.color.jian_browser_muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val details = label(12, R.color.jian_browser_muted).apply {
            setPaddingRelative(0, dp(3), 0, 0)
        }
        val transfer = JianChromeStyle.icon(this@JianDownloadsActivity, Icons.drawable.mozac_ic_pause_24,
            getString(R.string.jian_downloads_pause), JianChromeStyle.Tone.Download) {}
        val menu = JianChromeStyle.icon(this@JianDownloadsActivity, Icons.drawable.mozac_ic_ellipsis_vertical_24,
            getString(R.string.jian_downloads_task_actions)) {}
        val progress = ProgressBar(this@JianDownloadsActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            val accent = ColorStateList.valueOf(getColor(R.color.jian_download_queue_active))
            progressTintList = accent
            indeterminateTintList = accent
            progressBackgroundTintList = ColorStateList.valueOf(getColor(R.color.jian_browser_download_fill))
        }

        init {
            layout.gravity = Gravity.CENTER_VERTICAL
            layout.minimumHeight = dp(72)
            layout.setPaddingRelative(dp(12), dp(10), dp(4), dp(10))
            layout.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val text = LinearLayout(this@JianDownloadsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(0, 0, dp(12), 0)
            }
            (layout.layoutParams as RecyclerView.LayoutParams).setMargins(dp(6), dp(4), dp(6), dp(4))
            layout.addView(badge, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(10) })
            text.addView(name)
            text.addView(source)
            text.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)))
            text.addView(details)
            layout.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            layout.addView(transfer, LinearLayout.LayoutParams(dp(48), dp(48)))
            layout.addView(menu, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

    }

    private class SectionView(val label: TextView) : RecyclerView.ViewHolder(label)

    private inner class DownloadRows : ListAdapter<QueueRow, RecyclerView.ViewHolder>(DIFF) {
        override fun getItemViewType(position: Int) = if (getItem(position) is SectionRow) TYPE_SECTION else TYPE_TASK

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            if (viewType == TYPE_SECTION) {
                SectionView(label(16, R.color.jian_browser_ink).apply {
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPaddingRelative(dp(12), dp(12), dp(12), dp(4))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    ViewCompat.setAccessibilityHeading(this, true)
                })
            } else {
                RowView(LinearLayout(parent.context))
            }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = getItem(position)) {
                is SectionRow -> (holder as SectionView).label.text = row.day ?: getString(row.section.title)
                is DownloadRow -> bindTask(holder as RowView, row)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: List<Any>) {
            val row = getItem(position)
            if (holder is RowView && row is DownloadRow && payloads.isNotEmpty() && payloads.all { it === ProgressChanged }) {
                bindProgress(holder, row)
            } else {
                onBindViewHolder(holder, position)
            }
        }

        private fun bindTask(holder: RowView, row: DownloadRow) {
            val name = displayName(row.name)
            val source = row.source?.let(::displayHost)
            val description = source?.let { getString(R.string.jian_downloads_name_with_source, name, it) }
            val kind = category(row.name)
            holder.badge.apply {
                text = name.substringAfterLast('.', "").uppercase().takeIf { it.length in 1..5 } ?: "文件"
                tile(getColor(R.color.jian_browser_address), 8)
                setTextColor(getColor(R.color.jian_browser_system_ink))
            }
            holder.name.text = name
            holder.name.contentDescription = description
            holder.source.text = source
            holder.source.isVisible = source != null
            bindProgress(holder, row)
            val canOpen = row.status == Status.COMPLETED && !row.renaming
            holder.menu.isVisible = row.status in REMOVABLE || row.http && row.status.canCancelFromQueue()
            holder.menu.isEnabled = row.requested == null && !row.renaming
            holder.menu.setOnClickListener { anchor -> showTaskMenu(anchor, row.id) }
            holder.menu.contentDescription = getString(R.string.jian_downloads_named_action,
                getString(R.string.jian_downloads_task_actions), description ?: name)
            holder.menu.tooltipText = holder.menu.contentDescription
            val action = if (row.http) primaryAction(row.status) else null
            holder.transfer.isVisible = action != null
            holder.transfer.isEnabled = row.requested == null
            if (action != null) {
                holder.transfer.setImageResource(action.icon)
                holder.transfer.contentDescription = getString(R.string.jian_downloads_named_action,
                    getString(action.title), description ?: name)
                holder.transfer.tooltipText = holder.transfer.contentDescription
                holder.transfer.setOnClickListener { requestTransfer(row.id, action.request) }
            } else {
                holder.transfer.setOnClickListener(null)
            }
            holder.layout.tile(-1, 0)
            holder.layout.setOnClickListener(if (canOpen) View.OnClickListener { openDownload(row.id) } else null)
            holder.layout.isClickable = canOpen
            holder.layout.isFocusable = canOpen
        }

        private fun bindProgress(holder: RowView, row: DownloadRow) {
            val status = getString(row.requested?.feedback ?: when (row.status) {
                Status.INITIATED -> R.string.jian_downloads_waiting
                Status.DOWNLOADING -> if (row.merging) R.string.jian_media_exporting else R.string.jian_downloads_active
                Status.PAUSED -> R.string.jian_downloads_paused
                Status.CANCELLED -> R.string.jian_downloads_cancelled
                Status.FAILED -> row.failure?.label ?: R.string.jian_downloads_failed
                Status.COMPLETED -> R.string.jian_downloads_completed
            })
            val total = row.total?.takeIf { it > 0 }
            holder.details.setTextColor(getColor(if (row.requested != null) R.color.jian_browser_muted else when (row.status) {
                Status.DOWNLOADING -> R.color.jian_download_queue_active
                Status.FAILED -> R.color.jian_download_queue_failed
                Status.COMPLETED -> R.color.jian_download_queue_completed
                else -> R.color.jian_browser_muted
            }))
            val bytes = Formatter.formatShortFileSize(this@JianDownloadsActivity, row.bytes.coerceAtLeast(0))
            holder.details.text = when {
                row.status == Status.COMPLETED -> row.total?.takeIf { it >= 0 }?.let { completedBytes ->
                    getString(R.string.jian_downloads_bytes, status,
                        Formatter.formatShortFileSize(this@JianDownloadsActivity, completedBytes))
                } ?: status
                total != null -> getString(R.string.jian_downloads_pair, status, bytes,
                    Formatter.formatShortFileSize(this@JianDownloadsActivity, total))
                row.bytes > 0 -> getString(R.string.jian_downloads_bytes, status, bytes)
                else -> status
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (holder.sampleId != row.id || row.status != Status.DOWNLOADING || row.bytes < holder.sampleBytes || row.merging) {
                holder.sampleId = row.id
                holder.sampleTime = now
                holder.sampleBytes = row.bytes
                holder.rate = ""
            } else if (now - holder.sampleTime >= 500) {
                val speed = (row.bytes - holder.sampleBytes) * 1000 / (now - holder.sampleTime)
                holder.rate = Formatter.formatShortFileSize(this@JianDownloadsActivity, speed) + "/s"
                holder.sampleTime = now
                holder.sampleBytes = row.bytes
            }
            if (holder.rate.isNotEmpty()) holder.details.append("  ·  " + holder.rate)
            holder.progress.isVisible = row.status == Status.DOWNLOADING || row.status == Status.PAUSED && total != null
            holder.progress.isIndeterminate = total == null
            if (total != null) holder.progress.progress = (row.bytes.toDouble() / total * 1000).toInt().coerceIn(0, 1000)
        }
    }

    private fun sectionFor(status: Status) = when (status) {
        Status.INITIATED, Status.DOWNLOADING, Status.PAUSED -> QueueSection.Pending
        Status.FAILED -> QueueSection.Failed
        Status.COMPLETED, Status.CANCELLED -> QueueSection.Finished
    }

    private fun primaryAction(status: Status) = when (status) {
        Status.DOWNLOADING -> TaskAction.Pause
        Status.PAUSED -> TaskAction.Resume
        Status.FAILED -> TaskAction.Retry
        else -> null
    }

    private enum class QueueSection(val title: Int) {
        Pending(R.string.jian_download_queue_pending),
        Failed(R.string.jian_download_queue_failed_group),
        Finished(R.string.jian_download_queue_finished),
    }

    private enum class TaskAction(val title: Int, val icon: Int, val request: RequestKind) {
        Pause(R.string.jian_downloads_pause, Icons.drawable.mozac_ic_pause_24, RequestKind.Pause),
        Resume(R.string.jian_downloads_resume, Icons.drawable.mozac_ic_play_fill_24, RequestKind.Resume),
        Retry(R.string.jian_downloads_retry, R.drawable.jian_chrome_reload, RequestKind.Retry),
    }

    private enum class RequestKind(val action: String, val feedback: Int, val unavailable: Int) {
        Pause(JianFetchDownloadService.ACTION_PAUSE, R.string.jian_downloads_pause_requested,
            R.string.jian_downloads_action_unavailable),
        Resume(JianFetchDownloadService.ACTION_RESUME, R.string.jian_downloads_resume_requested,
            R.string.jian_downloads_action_unavailable),
        Retry(JianFetchDownloadService.ACTION_TRY_AGAIN, R.string.jian_downloads_retry_requested,
            R.string.jian_downloads_retry_unavailable),
        Cancel(JianFetchDownloadService.ACTION_CANCEL, R.string.jian_downloads_cancel_requested,
            R.string.jian_downloads_cancel_unavailable);

        fun accepts(status: Status) = when (this) {
            Pause -> status == Status.DOWNLOADING
            Resume -> status == Status.PAUSED
            Retry -> status == Status.FAILED
            Cancel -> status.canCancelFromQueue()
        }
    }

    private class TransferRequest(val kind: RequestKind)

    private sealed interface QueueRow
    private data class DownloadSearch(val active: Boolean = false, val query: String = "", val tab: Int = 0, val type: Int = 0)
    private data class SectionRow(val section: QueueSection, val day: String? = null) : QueueRow
    private data class DownloadRow(val id: String, val name: String?, val bytes: Long, val total: Long?, val status: Status,
        val http: Boolean, val created: Long, val source: String?, val requested: RequestKind? = null, val renaming: Boolean = false,
        val failure: DownloadFailureReason? = null, val merging: Boolean = false) : QueueRow
    private object ProgressChanged

    companion object {
        private const val EXTRA_PRIVATE = "privateDownloads"
        private const val SEARCH_QUERY = "downloadSearchQuery"
        private const val TYPE_SECTION = 0
        private const val TYPE_TASK = 1
        private val REMOVABLE = setOf(Status.COMPLETED, Status.FAILED, Status.CANCELLED)
        private val DIFF = object : DiffUtil.ItemCallback<QueueRow>() {
            override fun areItemsTheSame(oldItem: QueueRow, newItem: QueueRow) = when {
                oldItem is DownloadRow && newItem is DownloadRow -> oldItem.id == newItem.id
                oldItem is SectionRow && newItem is SectionRow -> oldItem == newItem
                else -> false
            }

            override fun areContentsTheSame(oldItem: QueueRow, newItem: QueueRow) = oldItem == newItem

            override fun getChangePayload(oldItem: QueueRow, newItem: QueueRow): Any? =
                if (oldItem is DownloadRow && newItem is DownloadRow &&
                    oldItem.copy(bytes = newItem.bytes, total = newItem.total) == newItem) ProgressChanged else null
        }

        fun open(context: Context, privateMode: Boolean) {
            context.startActivity(Intent(context, JianDownloadsActivity::class.java).putExtra(EXTRA_PRIVATE, privateMode))
        }
    }
}

private val downloadQueryWhitespace = Regex("[\\s\\p{Z}]+")

internal fun downloadFilenameFilter(query: String): (String) -> Boolean {
    val terms = query.split(downloadQueryWhitespace).filter(String::isNotEmpty)
    return { filename -> terms.all { filename.contains(it, ignoreCase = true) } }
}
