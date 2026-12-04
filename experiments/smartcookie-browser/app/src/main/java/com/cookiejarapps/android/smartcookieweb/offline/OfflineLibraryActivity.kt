// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.offline

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.PopupMenu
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
import com.cookiejarapps.android.smartcookieweb.IntentReceiverActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mozilla.components.ui.icons.R as Icons

internal class OfflineLibraryActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private lateinit var searchRow: LinearLayout
    private lateinit var search: EditText
    private lateinit var list: RecyclerView
    private lateinit var statusPanel: LinearLayout
    private lateinit var state: TextView
    private lateinit var retry: View
    private lateinit var openOriginal: View
    private val rows = Rows()
    private var load: Job? = null
    private var positionWrite: Job? = null
    private var displayedQuery: String? = null
    private var listRequest = 0L
    private var reading: Long? = null
    private var reader: OfflineReaderView? = null
    private var readerRevision: Long? = null
    private var savedReaderPosition: Int? = null
    private var readerCheckpoint: OfflineReadingCheckpoint? = null
    private var originalUrl: String? = null
    private val deleting = mutableSetOf<Long>()
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val percentFormat by lazy { NumberFormat.getPercentInstance(resources.configuration.locales[0]) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(JianChromeStyle.color(context, R.color.jian_browser_surface))
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setBackgroundColor(JianChromeStyle.color(context, R.color.jian_browser_library_fill))
        }
        top.addView(JianChromeStyle.icon(this, Icons.drawable.mozac_ic_back_24, getString(R.string.jian_browser_back),
            tone = JianChromeStyle.Tone.Library, click = ::goBack),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        title = label(20, R.color.jian_browser_library_ink).apply {
            setText(R.string.jian_offline_library)
            typeface = medium
        }
        ViewCompat.setAccessibilityHeading(title, true)
        top.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        openOriginal = JianChromeStyle.icon(this, Icons.drawable.mozac_ic_external_link_24,
            getString(R.string.jian_offline_open_original), tone = JianChromeStyle.Tone.Library) {
            originalUrl?.let(::openSource)
        }.apply { isVisible = false }
        top.addView(openOriginal, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top)
        search = EditText(this).apply {
            setSingleLine(true)
            minimumHeight = dp(52)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(InputFilter.LengthFilter(120))
            hint = getString(R.string.jian_offline_search)
            textSize = 16f
            setTextColor(JianChromeStyle.color(context, R.color.jian_browser_ink))
            setHintTextColor(getColor(R.color.jian_browser_muted))
            val searchIcon = context.getDrawable(Icons.drawable.mozac_ic_search_24)?.mutate()
            searchIcon?.setTint(getColor(R.color.jian_browser_library_ink))
            setCompoundDrawablesRelativeWithIntrinsicBounds(searchIcon, null, null, null)
            compoundDrawablePadding = dp(8)
            background = JianChromeStyle.background(context)
            setPaddingRelative(dp(12), dp(6), dp(12), dp(6))
            setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                WindowCompat.getInsetsController(window, this).hide(WindowInsetsCompat.Type.ime())
                true
            }
            setText(savedInstanceState?.getString(SEARCH_QUERY).orEmpty())
        }
        searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = JianChromeStyle.shape(context, getColor(R.color.jian_browser_library_fill), 12)
            addView(search, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        val clearSearch = JianChromeStyle.icon(this, Icons.drawable.mozac_ic_cross_24, getString(R.string.jian_offline_clear_search)) {
            search.requestFocus()
            search.text.clear()
        }.apply { isVisible = search.text.isNotEmpty() }
        searchRow.addView(clearSearch, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(searchRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = dp(16); marginEnd = dp(16); topMargin = dp(12); bottomMargin = dp(8)
        })
        state = label(16, R.color.jian_browser_muted).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        retry = AppCompatButton(this).apply {
            setText(R.string.jian_offline_retry)
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(getColor(R.color.jian_browser_library_ink))
            background = JianChromeStyle.background(context, tone = JianChromeStyle.Tone.Library)
            setOnClickListener {
                showStatus(R.string.jian_offline_list_loading)
                refresh()
            }
        }
        statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(state, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(retry, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        root.addView(statusPanel, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = rows
            itemAnimator = null
        }
        root.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.isFocusableInTouchMode = true
        setContentView(root)
        root.requestFocus()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        search.doAfterTextChanged {
            clearSearch.isVisible = !it.isNullOrEmpty()
            displayedQuery = null
            if (reading == null) refresh()
        }
        val restored = savedInstanceState?.getLong(EXTRA_ARTICLE_ID, 0L) ?: intent.getLongExtra(EXTRA_ARTICLE_ID, 0L)
        val checkpoint = savedInstanceState?.let { state ->
            if (state.containsKey(READING_REVISION) && state.containsKey(READING_POSITION)) {
                OfflineReadingCheckpoint(state.getLong(READING_REVISION), state.getInt(READING_POSITION))
            } else null
        }
        if (restored > 0) open(restored, checkpoint) else showLibrary()
    }

    private fun refresh() {
        val query = search.text.toString()
        val request = ++listRequest
        load?.cancel()
        load = lifecycleScope.launch {
            try {
                positionWrite?.join()
                val matches = components.offlineLibrary.entries(query)
                if (reading != null) return@launch
                rows.submitList(matches) {
                    if (reading != null || request != listRequest) return@submitList
                    displayedQuery = query
                    if (matches.isEmpty()) {
                        showStatus(if (query.isBlank()) R.string.jian_offline_empty else R.string.jian_offline_no_results)
                    } else {
                        statusPanel.isVisible = false
                        list.isVisible = true
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                showStatus(R.string.jian_offline_list_failed, canRetry = true)
            }
        }
    }

    private fun showStatus(message: Int, canRetry: Boolean = false) {
        list.isVisible = false
        state.setText(message)
        retry.isVisible = canRetry
        statusPanel.isVisible = true
    }

    private fun showLibrary() {
        reading = null
        title.setText(R.string.jian_offline_library)
        searchRow.isVisible = true
        showStatus(R.string.jian_offline_list_loading)
        refresh()
    }

    private fun open(id: Long, checkpoint: OfflineReadingCheckpoint? = null) {
        if (reading != null) return
        reading = id
        readerCheckpoint = checkpoint
        WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
        searchRow.isVisible = false
        showStatus(R.string.jian_offline_loading)
        load?.cancel()
        load = lifecycleScope.launch {
            try {
                val article = components.offlineLibrary.load(id) ?: error("Missing offline article")
                if (reading != id) return@launch
                title.setText(R.string.jian_offline_reading)
                val revision = article.entry.revision
                val position = offlineReadingRestorePosition(revision, article.entry.position, checkpoint)
                readerCheckpoint = OfflineReadingCheckpoint(revision, position)
                val view = OfflineReaderView(this@OfflineLibraryActivity).apply {
                    settings.javaScriptEnabled = false
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                        override fun onPageFinished(view: WebView, url: String?) {
                            if (reader !== view || reading != id || savedReaderPosition != null) return
                            view.postVisualStateCallback(id, object : WebView.VisualStateCallback() {
                                override fun onComplete(requestId: Long) {
                                    val current = reader ?: return
                                    if (current !== view || reading != id || savedReaderPosition != null) return
                                    current.scrollTo(0, offlineReadingOffset(position, current.scrollableHeight()))
                                    savedReaderPosition = article.entry.position
                                }
                            })
                        }
                    }
                }
                reader = view
                readerRevision = revision
                statusPanel.isVisible = false
                root.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                val html = OfflineArticleHtml.document(article.entry.title, article.entry.url, article.html)
                view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                originalUrl = article.entry.url.takeIf(JianWebAppUrl::browserUrl)
                openOriginal.isVisible = originalUrl != null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                closeReader()
                showLibrary()
                Snackbar.make(root, R.string.jian_offline_open_failed, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun openSource(url: String) {
        if (isFinishing || !JianWebAppUrl.browserUrl(url)) return
        if (intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)) {
            setResult(SettingsActivity.RESULT_OPEN_PAGE, SettingsActivity.pageResult(url, newTab = true))
            finish()
        } else {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, IntentReceiverActivity::class.java))
        }
    }

    private fun showEntryMenu(anchor: View, row: OfflineLibrary.Entry) {
        if (!canActOnEntry(row)) return
        PopupMenu(this, anchor, Gravity.END).apply {
            if (JianWebAppUrl.browserUrl(row.url)) {
                menu.add(R.string.jian_offline_open_original).setOnMenuItemClickListener {
                    if (canActOnEntry(row)) openSource(row.url)
                    true
                }
            }
            menu.add(R.string.jian_offline_remove_copy).setOnMenuItemClickListener {
                if (canActOnEntry(row)) confirmDelete(row)
                true
            }
        }.show()
    }

    private fun canActOnEntry(row: OfflineLibrary.Entry): Boolean {
        if (reading != null || isFinishing || row.id in deleting) return false
        if (list.isVisible && displayedQuery == search.text.toString() &&
            rows.currentList.any { it.id == row.id && it.revision == row.revision }) return true
        Snackbar.make(root, R.string.jian_offline_search_changed, Snackbar.LENGTH_SHORT).show()
        return false
    }

    private fun confirmDelete(row: OfflineLibrary.Entry) {
        MaterialAlertDialogBuilder(this).setTitle(R.string.jian_offline_delete_question)
            .setMessage(row.title).setNegativeButton(R.string.jian_shortcut_cancel, null)
            .setPositiveButton(R.string.jian_offline_delete) { _, _ ->
                if (!canActOnEntry(row) || !deleting.add(row.id)) return@setPositiveButton
                lifecycleScope.launch {
                    try {
                        val removed = components.offlineLibrary.delete(row)
                        if (reading == null) {
                            refresh()
                            Snackbar.make(root, if (removed) R.string.jian_offline_deleted else R.string.jian_offline_copy_changed,
                                Snackbar.LENGTH_SHORT).show()
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Snackbar.make(root, R.string.jian_offline_delete_failed, Snackbar.LENGTH_LONG).show() }
                    finally { deleting.remove(row.id) }
                }
            }.show()
    }

    private fun goBack() {
        if (reading == null) { finish(); return }
        load?.cancel()
        closeReader()
        showLibrary()
    }

    private fun closeReader() {
        saveReaderPosition()
        originalUrl = null
        openOriginal.isVisible = false
        reader?.let { view ->
            root.removeView(view)
            view.destroy()
        }
        reader = null
        readerRevision = null
        savedReaderPosition = null
        readerCheckpoint = null
    }

    private fun visibleReaderPosition(): Int? {
        if (savedReaderPosition == null) return null
        val view = reader ?: return null
        return offlineReadingPosition(view.scrollY, view.scrollableHeight())
    }

    private fun saveReaderPosition() {
        val id = reading ?: return
        val revision = readerRevision ?: return
        val previous = savedReaderPosition ?: return
        val position = visibleReaderPosition() ?: return
        readerCheckpoint = OfflineReadingCheckpoint(revision, position)
        if (position == previous) return
        savedReaderPosition = position
        val library = components.offlineLibrary
        positionWrite = components.applicationScope.launch {
            try {
                library.savePosition(id, revision, position)
            } catch (error: SQLiteException) {
                Log.w("OfflineLibrary", "Could not save reading position", error)
            }
        }
    }

    override fun onStop() {
        saveReaderPosition()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(EXTRA_ARTICLE_ID, reading ?: 0L)
        outState.putString(SEARCH_QUERY, search.text.toString())
        val visibleCheckpoint = readerRevision?.let { revision ->
            visibleReaderPosition()?.let { position -> OfflineReadingCheckpoint(revision, position) }
        }
        (visibleCheckpoint ?: readerCheckpoint)?.let { checkpoint ->
            outState.putLong(READING_REVISION, checkpoint.revision)
            outState.putInt(READING_POSITION, checkpoint.position)
        }
    }

    override fun onDestroy() { closeReader(); super.onDestroy() }

    private fun dp(value: Int) = JianChromeStyle.dp(this, value)
    private fun label(sp: Int, color: Int) = TextView(this).apply {
        textSize = sp.toFloat(); setTextColor(JianChromeStyle.color(context, color))
    }

    private class OfflineReaderView(context: Context) : WebView(context) {
        fun scrollableHeight(): Int = computeVerticalScrollRange() - computeVerticalScrollExtent()
    }

    companion object {
        private const val EXTRA_ARTICLE_ID = "reading"
        private const val EXTRA_FROM_SETTINGS = "from_settings"
        private const val SEARCH_QUERY = "offline_search_query"
        private const val READING_REVISION = "offline_reading_revision"
        private const val READING_POSITION = "offline_reading_position"

        internal fun settingsIntent(context: Context): Intent =
            Intent(context, OfflineLibraryActivity::class.java).putExtra(EXTRA_FROM_SETTINGS, true)

        internal fun readIntent(context: Context, id: Long): Intent =
            Intent(context, OfflineLibraryActivity::class.java).putExtra(EXTRA_ARTICLE_ID, id)
    }

    private inner class Rows : ListAdapter<OfflineLibrary.Entry, Row>(object : DiffUtil.ItemCallback<OfflineLibrary.Entry>() {
        override fun areItemsTheSame(old: OfflineLibrary.Entry, new: OfflineLibrary.Entry) = old.id == new.id
        override fun areContentsTheSame(old: OfflineLibrary.Entry, new: OfflineLibrary.Entry) = old == new
    }) {
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int) = Row()
        override fun onBindViewHolder(holder: Row, position: Int) = holder.bind(getItem(position))
    }

    private inner class Row : RecyclerView.ViewHolder(LinearLayout(this@OfflineLibraryActivity).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(8), 0)
        layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }) {
        private val wrapper = itemView as LinearLayout
        private val head = label(16, R.color.jian_browser_ink).apply {
            typeface = medium
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val source = label(13, R.color.jian_browser_muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private var entry: OfflineLibrary.Entry? = null
        private val labels = LinearLayout(this@OfflineLibraryActivity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(64)
            setPadding(dp(4), dp(8), dp(8), dp(8))
            background = JianChromeStyle.background(context)
            isFocusable = true
            setOnClickListener { entry?.let { if (canActOnEntry(it)) open(it.id) } }
            addView(head)
            addView(source, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        }
        private val more = JianChromeStyle.icon(this@OfflineLibraryActivity, Icons.drawable.mozac_ic_ellipsis_vertical_24,
            getString(R.string.abc_action_menu_overflow_description)) {}.apply {
            setOnClickListener { anchor -> entry?.let { showEntryMenu(anchor, it) } }
        }

        init {
            wrapper.addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            wrapper.addView(more, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        fun bind(row: OfflineLibrary.Entry) {
            entry = row
            head.text = row.title
            val host = Uri.parse(row.url).host ?: row.url
            val progress = offlineReadingPercent(row.position)
            source.text = if (progress == null) host else {
                getString(R.string.jian_offline_progress_source, percentFormat.format(progress / 100.0), host)
            }
            more.contentDescription = getString(R.string.jian_offline_actions_named, row.title)
            more.tooltipText = more.contentDescription
        }
    }
}
