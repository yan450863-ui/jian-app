package com.cookiejarapps.android.smartcookieweb.downloads

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.app.DownloadManager.EXTRA_DOWNLOAD_ID
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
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
import com.cookiejarapps.android.smartcookieweb.downloads.ac.isHttpTransfer
import mozilla.components.lib.state.ext.flowScoped
import mozilla.components.ui.icons.R as Icons

internal class JianDownloadsActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var empty: TextView
    private lateinit var list: RecyclerView
    private lateinit var rows: DownloadRows
    private val privateMode by lazy { intent.getBooleanExtra(EXTRA_PRIVATE, false) }
    private val pendingRetries = MutableStateFlow<Map<String, Any>>(emptyMap())
    private var scope: CoroutineScope? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (privateMode) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(JianChromeStyle.color(context, R.color.jian_browser_surface))
        }
        val tone = if (privateMode) JianChromeStyle.Tone.Private else JianChromeStyle.Tone.Download
        val heading = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPaddingRelative(dp(4), dp(4), dp(16), dp(4))
        }
        heading.addView(JianChromeStyle.icon(this, Icons.drawable.mozac_ic_back_24,
            getString(R.string.jian_browser_back)) { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val title = label(20, tone.ink).apply {
            text = getString(if (privateMode) R.string.jian_downloads_private else R.string.jian_browser_downloads)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val icon = if (privateMode) Icons.drawable.mozac_ic_private_mode_24 else Icons.drawable.mozac_ic_download_24
            setCompoundDrawablesRelative(JianChromeStyle.badge(context, icon, tone, true, true), null, null, null)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(10)
        }
        ViewCompat.setAccessibilityHeading(title, true)
        heading.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(heading)
        root.addView(View(this).apply { setBackgroundColor(getColor(R.color.jian_browser_menu_divider)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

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
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }

    override fun onStart() {
        super.onStart()
        scope = components.store.flowScoped(dispatcher = Dispatchers.Main) { flow ->
            flow.map { state ->
                state.downloads.values.asSequence()
                    .filter { it.private == privateMode }
                    .sortedWith(compareByDescending<DownloadState> { it.createdTime }.thenBy { it.id })
                    .map { DownloadRow(it.id, it.fileName, it.currentBytesCopied, it.contentLength, it.status, it.isHttpTransfer()) }
                    .toList()
            }.distinctUntilChanged().combine(pendingRetries) { downloads, pending ->
                downloads.map { row ->
                    if (row.status == Status.FAILED && row.id in pending) row.copy(retryPending = true) else row
                }
            }.collect { downloads ->
                val pending = pendingRetries.value
                pendingRetries.value = pending.filterKeys { id -> currentDownload(id)?.status == Status.FAILED }
                empty.isVisible = downloads.isEmpty()
                list.isVisible = downloads.isNotEmpty()
                val sections = downloads.groupBy { sectionFor(it.status) }
                rows.submitList(buildList {
                    for (section in QueueSection.entries) {
                        val tasks = sections[section] ?: continue
                        add(SectionRow(section))
                        addAll(tasks)
                    }
                })
            }
        }
    }

    override fun onStop() {
        scope?.cancel()
        scope = null
        super.onStop()
    }

    private fun showTaskMenu(anchor: View, id: String) {
        if (id in pendingRetries.value || currentDownload(id)?.status !in REMOVABLE) return
        val popup = PopupMenu(this, anchor)
        popup.menu.add(R.string.jian_downloads_remove_record).setOnMenuItemClickListener {
            if (id !in pendingRetries.value && currentDownload(id)?.status in REMOVABLE) {
                components.downloadsUseCases.removeDownload(id, removeFromDisk = false)
            }
            true
        }
        popup.show()
    }

    private fun currentDownload(id: String): DownloadState? =
        components.store.state.downloads[id]?.takeIf { it.private == privateMode }

    private fun canRetry(download: DownloadState) = download.status == Status.FAILED && download.isHttpTransfer()

    private fun retryDownload(id: String) {
        val download = currentDownload(id)?.takeIf(::canRetry) ?: return
        if (id in pendingRetries.value) return
        val requested = try {
            startService(Intent(this, DownloadService::class.java)
                .setAction(JianFetchDownloadService.ACTION_TRY_AGAIN).putExtra(EXTRA_DOWNLOAD_ID, download.id)) != null
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!requested) {
            Snackbar.make(root, R.string.jian_downloads_retry_unavailable, Snackbar.LENGTH_LONG).show()
            return
        }
        val request = Any()
        pendingRetries.value = pendingRetries.value + (id to request)
        Snackbar.make(root, R.string.jian_downloads_retry_requested, Snackbar.LENGTH_SHORT).show()
        lifecycleScope.launch {
            delay(3_000)
            if (pendingRetries.value[id] === request) pendingRetries.value = pendingRetries.value - id
        }
    }

    private fun toggleTransfer(id: String, expectedStatus: Status) {
        val task = currentDownload(id)?.takeIf { it.isHttpTransfer() && it.status == expectedStatus } ?: return
        try {
            when (task.status) {
                Status.DOWNLOADING -> sendBroadcast(Intent(JianFetchDownloadService.ACTION_PAUSE)
                    .setPackage(packageName).putExtra(INTENT_EXTRA_DOWNLOAD_ID, id))
                Status.PAUSED -> startService(Intent(this, DownloadService::class.java)
                    .setAction(JianFetchDownloadService.ACTION_RESUME).putExtra(EXTRA_DOWNLOAD_ID, id))
                else -> Unit
            }
        } catch (_: IllegalStateException) {
            Snackbar.make(root, R.string.jian_downloads_action_unavailable, Snackbar.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Snackbar.make(root, R.string.jian_downloads_action_unavailable, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun openDownload(id: String) {
        val download = currentDownload(id)?.takeIf { it.status == Status.COMPLETED } ?: return
        try {
            val open = components.downloadFileUtils.createOpenFileIntent(
                download.fileName, download.directoryPath, download.contentType)
            if (open?.action == Intent.ACTION_VIEW && open.data?.scheme == "content") {
                startActivity(open)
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

    private fun dp(value: Int) = JianChromeStyle.dp(this, value)

    private inner class RowView(val layout: LinearLayout) : RecyclerView.ViewHolder(layout) {
        val name = label(16, R.color.jian_browser_ink).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val details = label(14, R.color.jian_browser_muted).apply {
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
            text.addView(name)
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
                SectionView(label(13, R.color.jian_browser_muted).apply {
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
                is SectionRow -> (holder as SectionView).label.setText(row.section.title)
                is DownloadRow -> bindTask(holder as RowView, row)
            }
        }

        private fun bindTask(holder: RowView, row: DownloadRow) {
            val name = row.name?.takeIf { it.isNotBlank() } ?: getString(R.string.jian_downloads_unnamed)
            holder.name.text = name
            val status = getString(if (row.retryPending) R.string.jian_downloads_retry_requested else when (row.status) {
                Status.INITIATED -> R.string.jian_downloads_waiting
                Status.DOWNLOADING -> R.string.jian_downloads_active
                Status.PAUSED -> R.string.jian_downloads_paused
                Status.CANCELLED -> R.string.jian_downloads_cancelled
                Status.FAILED -> R.string.jian_downloads_failed
                Status.COMPLETED -> R.string.jian_downloads_completed
            })
            val total = row.total?.takeIf { it > 0 }
            holder.details.setTextColor(getColor(if (row.retryPending) R.color.jian_browser_muted else when (row.status) {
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
            holder.progress.isVisible = row.status == Status.DOWNLOADING || row.status == Status.PAUSED && total != null
            holder.progress.isIndeterminate = total == null
            if (total != null) holder.progress.progress = (row.bytes.toDouble() / total * 1000).toInt().coerceIn(0, 1000)
            val canOpen = row.status == Status.COMPLETED
            holder.menu.isVisible = row.status in REMOVABLE
            holder.menu.isEnabled = !row.retryPending
            holder.menu.setOnClickListener { anchor -> showTaskMenu(anchor, row.id) }
            holder.menu.contentDescription = getString(R.string.jian_downloads_named_action,
                getString(R.string.jian_downloads_task_actions), name)
            holder.menu.tooltipText = holder.menu.contentDescription
            val action = if (row.http) primaryAction(row.status) else null
            holder.transfer.isVisible = action != null
            holder.transfer.isEnabled = !row.retryPending
            if (action != null) {
                holder.transfer.setImageResource(action.icon)
                holder.transfer.contentDescription = getString(R.string.jian_downloads_named_action, getString(action.title), name)
                holder.transfer.tooltipText = holder.transfer.contentDescription
                holder.transfer.setOnClickListener {
                    if (action == TaskAction.Retry) retryDownload(row.id) else toggleTransfer(row.id, row.status)
                }
            } else {
                holder.transfer.setOnClickListener(null)
            }
            holder.layout.background = if (canOpen) JianChromeStyle.background(holder.layout.context, 8) else null
            holder.layout.setOnClickListener(if (canOpen) View.OnClickListener { openDownload(row.id) } else null)
            holder.layout.isClickable = canOpen
            holder.layout.isFocusable = canOpen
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

    private enum class TaskAction(val title: Int, val icon: Int) {
        Pause(R.string.jian_downloads_pause, Icons.drawable.mozac_ic_pause_24),
        Resume(R.string.jian_downloads_resume, Icons.drawable.mozac_ic_play_fill_24),
        Retry(R.string.jian_downloads_retry, R.drawable.jian_chrome_reload),
    }

    private sealed interface QueueRow
    private data class SectionRow(val section: QueueSection) : QueueRow
    private data class DownloadRow(val id: String, val name: String?, val bytes: Long, val total: Long?, val status: Status,
        val http: Boolean, val retryPending: Boolean = false) : QueueRow

    companion object {
        private const val EXTRA_PRIVATE = "privateDownloads"
        private const val TYPE_SECTION = 0
        private const val TYPE_TASK = 1
        private val REMOVABLE = setOf(Status.COMPLETED, Status.FAILED, Status.CANCELLED)
        private val DIFF = object : DiffUtil.ItemCallback<QueueRow>() {
            override fun areItemsTheSame(oldItem: QueueRow, newItem: QueueRow) = when {
                oldItem is DownloadRow && newItem is DownloadRow -> oldItem.id == newItem.id
                oldItem is SectionRow && newItem is SectionRow -> oldItem.section == newItem.section
                else -> false
            }

            override fun areContentsTheSame(oldItem: QueueRow, newItem: QueueRow) = oldItem == newItem
        }

        fun open(context: Context, privateMode: Boolean) {
            context.startActivity(Intent(context, JianDownloadsActivity::class.java).putExtra(EXTRA_PRIVATE, privateMode))
        }
    }
}
