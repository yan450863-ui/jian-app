// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.offline

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mozilla.components.ui.icons.R as Icons

internal class OfflineLibraryActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private lateinit var search: EditText
    private lateinit var list: RecyclerView
    private lateinit var state: TextView
    private lateinit var openOriginal: View
    private val rows = Rows()
    private var load: Job? = null
    private var reading: Long? = null
    private var reader: WebView? = null
    private var originalUrl: String? = null
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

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
            originalUrl?.let { url ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, IntentReceiverActivity::class.java))
            }
        }.apply { isVisible = false }
        top.addView(openOriginal, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top)
        search = EditText(this).apply {
            setSingleLine(true)
            minimumHeight = dp(52)
            filters = arrayOf(InputFilter.LengthFilter(120))
            hint = getString(R.string.jian_offline_search)
            textSize = 16f
            setTextColor(JianChromeStyle.color(context, R.color.jian_browser_ink))
            setHintTextColor(getColor(R.color.jian_browser_muted))
            val searchIcon = context.getDrawable(Icons.drawable.mozac_ic_search_24)?.mutate()
            searchIcon?.setTint(getColor(R.color.jian_browser_library_ink))
            setCompoundDrawablesRelativeWithIntrinsicBounds(searchIcon, null, null, null)
            compoundDrawablePadding = dp(8)
            background = JianChromeStyle.background(context, tone = JianChromeStyle.Tone.Library)
            setPaddingRelative(dp(12), dp(6), dp(12), dp(6))
        }
        root.addView(search, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = dp(16); marginEnd = dp(16); topMargin = dp(12); bottomMargin = dp(8)
        })
        state = label(16, R.color.jian_browser_muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(state, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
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
        search.doAfterTextChanged { if (reading == null) refresh() }
        val restored = savedInstanceState?.getLong(EXTRA_ARTICLE_ID, 0L) ?: intent.getLongExtra(EXTRA_ARTICLE_ID, 0L)
        if (restored > 0) open(restored) else refresh()
    }

    private fun refresh() {
        val query = search.text.toString()
        load?.cancel()
        load = lifecycleScope.launch {
            try {
                val matches = components.offlineLibrary.entries(query)
                if (reading != null) return@launch
                rows.submitList(matches)
                list.isVisible = matches.isNotEmpty()
                state.isVisible = matches.isEmpty()
                state.setText(if (query.isBlank()) R.string.jian_offline_empty else R.string.jian_offline_no_results)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                list.isVisible = false
                state.isVisible = true
                state.setText(R.string.jian_offline_open_failed)
            }
        }
    }

    private fun open(id: Long) {
        if (reading != null) return
        reading = id
        WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
        search.isVisible = false
        list.isVisible = false
        state.isVisible = true
        state.setText(R.string.jian_offline_loading)
        load?.cancel()
        load = lifecycleScope.launch {
            try {
                val article = components.offlineLibrary.load(id) ?: error("Missing offline article")
                if (reading != id) return@launch
                title.setText(R.string.jian_offline_reading)
                val view = WebView(this@OfflineLibraryActivity).apply {
                    settings.javaScriptEnabled = false
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    }
                }
                reader = view
                state.isVisible = false
                root.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                val html = OfflineArticleHtml.document(article.entry.title, article.entry.url, article.html)
                view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                originalUrl = article.entry.url.takeIf(JianWebAppUrl::browserUrl)
                openOriginal.isVisible = originalUrl != null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                closeReader()
                reading = null
                title.setText(R.string.jian_offline_library)
                search.isVisible = true
                refresh()
                Snackbar.make(root, R.string.jian_offline_open_failed, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmDelete(row: OfflineLibrary.Entry) {
        MaterialAlertDialogBuilder(this).setTitle(R.string.jian_offline_delete_question)
            .setMessage(row.title).setNegativeButton(R.string.jian_shortcut_cancel, null)
            .setPositiveButton(R.string.jian_offline_delete) { _, _ ->
                lifecycleScope.launch {
                    try {
                        components.offlineLibrary.delete(row.id)
                        if (reading == null) refresh()
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Snackbar.make(root, R.string.jian_offline_delete_failed, Snackbar.LENGTH_LONG).show() }
                }
            }.show()
    }

    private fun goBack() {
        if (reading == null) { finish(); return }
        load?.cancel()
        closeReader()
        reading = null
        title.setText(R.string.jian_offline_library)
        search.isVisible = true
        refresh()
    }

    private fun closeReader() {
        originalUrl = null
        openOriginal.isVisible = false
        reader?.let { view ->
            root.removeView(view)
            view.destroy()
        }
        reader = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(EXTRA_ARTICLE_ID, reading ?: 0L)
    }

    override fun onDestroy() { closeReader(); super.onDestroy() }

    private fun dp(value: Int) = JianChromeStyle.dp(this, value)
    private fun label(sp: Int, color: Int) = TextView(this).apply {
        textSize = sp.toFloat(); setTextColor(JianChromeStyle.color(context, color))
    }

    companion object {
        private const val EXTRA_ARTICLE_ID = "reading"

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
            setOnClickListener { entry?.let { open(it.id) } }
            addView(head)
            addView(source, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        }
        private val delete = JianChromeStyle.icon(this@OfflineLibraryActivity, Icons.drawable.mozac_ic_delete_24,
            getString(R.string.jian_offline_delete)) { entry?.let(::confirmDelete) }

        init {
            wrapper.addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            wrapper.addView(delete, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        fun bind(row: OfflineLibrary.Entry) {
            entry = row
            head.text = row.title
            source.text = android.net.Uri.parse(row.url).host ?: row.url
            delete.contentDescription = getString(R.string.jian_offline_delete_named, row.title)
        }
    }
}
