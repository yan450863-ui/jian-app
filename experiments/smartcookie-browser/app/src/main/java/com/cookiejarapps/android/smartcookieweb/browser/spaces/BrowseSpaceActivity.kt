// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.spaces

import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle as Chrome
import com.cookiejarapps.android.smartcookieweb.ecosystem.BLANK_TASK_URL
import com.cookiejarapps.android.smartcookieweb.ecosystem.showTaskPreview
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.search.AddressBarInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.selectedOrDefaultSearchEngine
import mozilla.components.concept.engine.EngineView
import mozilla.components.feature.search.ext.buildSearchUrl
import mozilla.components.feature.session.SessionFeature
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.ktx.kotlin.toNormalizedUrl

internal class BrowseSpaceActivity : AppCompatActivity() {
    private lateinit var group: BrowseSpaces.Group
    private lateinit var engineView: EngineView
    private var feature: SessionFeature? = null
    private var observing: Job? = null
    private lateinit var label: TextView
    private lateinit var address: EditText
    private lateinit var empty: LinearLayout
    private lateinit var heading: TextView
    private lateinit var subtitle: TextView
    private lateinit var previous: View
    private lateinit var next: View
    private lateinit var reload: ImageButton
    private lateinit var count: TextView
    private lateinit var task: TextView
    private lateinit var progress: ProgressBar
    private var shown: String? = null
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = savedInstanceState?.getString("space") ?: intent.getStringExtra("space")
        val space = BrowseSpace.entries.find { it.key == key && it != BrowseSpace.GENERAL } ?: return finish()
        group = components.spaces.group(space)
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (space == BrowseSpace.TEMPORARY) window.addFlags(FLAG_SECURE)
        buildViews()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (address.hasFocus()) endEdit() else if (feature?.onBackPressed() != true) finish()
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::group.isInitialized) outState.putString("space", group.space.key)
        super.onSaveInstanceState(outState)
    }

    private fun switch(space: BrowseSpace) {
        if (space == BrowseSpace.GENERAL) return finish()
        endEdit()
        detach()
        if (group.space == BrowseSpace.TEMPORARY) group.reset()
        group = components.spaces.group(space)
        shown = null
        attach()
    }

    private fun attach() {
        val bound = group
        if (bound.manualTabs.isEmpty()) bound.add()
        val style = bound.space.style
        label.setText(style.title)
        label.setTextColor(Chrome.color(this, style.tone.ink))
        label.background = Chrome.background(this, 14, style.tone)
        label.contentDescription = "${label.text}，${getString(R.string.jian_space_switch)}"
        feature = SessionFeature(bound.store, bound.actions.goBack, bound.actions.goForward, engineView).also { it.start() }
        observing = lifecycleScope.launch {
            bound.store.flow().combine(components.ecosystemPageRead.taskTab) { state, _ -> state }.collect { state ->
                if (bound !== group) return@collect
                task.isVisible = bound.taskId != null
                val tab = state.selectedTab?.takeIf { it.contextId == bound.contextId && it.id != bound.taskId } ?: return@collect
                val page = tab.content
                val blank = page.url == BLANK_TASK_URL
                val crashed = tab.engineState.crashed
                if (tab.id != shown) {
                    shown = tab.id
                    if (address.hasFocus()) endEdit()
                }
                if (!address.hasFocus()) showAddress()
                previous.isEnabled = page.canGoBack && !crashed
                next.isEnabled = page.canGoForward && !crashed
                reload.isEnabled = !blank && !crashed
                if (loading != page.loading) {
                    loading = page.loading
                    reload.setImageResource(if (loading) R.drawable.jian_chrome_stop else R.drawable.jian_chrome_reload)
                    reload.contentDescription = getString(if (loading) R.string.jian_browser_stop else R.string.jian_browser_reload)
                    reload.tooltipText = reload.contentDescription
                }
                count.text = bound.manualTabs.size.toString()
                count.contentDescription = getString(R.string.jian_browser_tabs, bound.manualTabs.size)
                progress.isVisible = !blank && loading
                progress.progress = page.progress
                empty.isVisible = blank || crashed
                heading.setText(if (crashed) R.string.jian_space_failed else style.title)
                subtitle.text = getString(style.detail) + "\n\n" + getString(R.string.jian_space_limits)
            }
        }
    }

    private fun detach() {
        observing?.cancel()
        feature?.stop()
        feature = null
    }

    override fun onStart() {
        super.onStart()
        if (!::engineView.isInitialized) return
        engineView.onStart()
        attach()
    }

    override fun onStop() {
        if (::engineView.isInitialized) {
            detach()
            engineView.onStop()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (::engineView.isInitialized) engineView.onDestroy()
        if (::group.isInitialized && !isChangingConfigurations && group.space == BrowseSpace.TEMPORARY) group.reset()
        super.onDestroy()
    }

    private fun showAddress() {
        val value = group.store.state.selectedTab?.content?.url?.takeUnless { it == BLANK_TASK_URL }.orEmpty()
        if (address.text.toString() != value) address.setText(value)
        address.setSelection(0)
    }

    private fun endEdit() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
        showAddress()
    }

    private fun navigate() {
        val input = AddressBarInput.from(address.text.toString()) ?: return
        val tab = group.store.state.selectedTab ?: return
        val url = if (input.opensAddress) input.text.toNormalizedUrl() else
            components.store.state.search.selectedOrDefaultSearchEngine(tab.content.private)?.buildSearchUrl(input.text)
        if (url == null || !JianWebAppUrl.browserUrl(url)) {
            address.error = getString(R.string.jian_homepage_url_invalid)
            return
        }
        endEdit()
        group.actions.loadUrl(url, tab.id)
    }

    private fun preview(id: String) {
        val bound = group
        if (bound.taskId == id) showTaskPreview(id) { if (group === bound) bound.select(id) }
    }

    private fun buildViews() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            setBackgroundColor(Chrome.color(context, R.color.jian_browser_surface))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val touch = dp(48)
        top.addView(Chrome.icon(this, R.drawable.mozac_ic_cross_24, getString(R.string.jian_space_return)) { finish() }, touch, touch)
        label = caption("", 15f).apply {
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), 0, dp(10), 0)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.jian_chrome_down, 0)
            compoundDrawablePadding = dp(6)
            setOnClickListener { chooseSpace(group.space, ::switch) }
        }
        top.addView(label, LayoutParams(0, touch, 1f))
        top.addView(Chrome.icon(this, R.drawable.jian_chrome_clean, getString(R.string.jian_space_clear)) { confirmReset(group) }, touch, touch)
        root.addView(top, MATCH_PARENT, WRAP_CONTENT)
        task = caption(getString(R.string.jian_space_ai_task), 14f, R.color.jian_browser_extension_ink).apply {
            isVisible = false
            gravity = Gravity.CENTER
            background = Chrome.background(context, 14, Chrome.Tone.Extension)
            setOnClickListener { group.taskId?.let(::preview) }
        }
        root.addView(task, LayoutParams(MATCH_PARENT, touch).apply { setMargins(dp(12), 0, dp(12), dp(6)) })
        address = EditText(this).apply {
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setSingleLine()
            setSelectAllOnFocus(true)
            textDirection = View.TEXT_DIRECTION_LTR
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setHint(R.string.jian_browser_search)
            textSize = 16f
            setTextColor(Chrome.ink(context))
            setHintTextColor(Chrome.color(context, R.color.jian_browser_muted))
            setPadding(dp(16), 0, dp(16), 0)
            background = Chrome.shape(context, Chrome.color(context, R.color.jian_browser_address), 24)
            setOnFocusChangeListener { _, focused -> if (!focused) showAddress() }
            setOnEditorActionListener { _, action, event ->
                val go = action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (go) navigate()
                go
            }
        }
        root.addView(address, LayoutParams(MATCH_PARENT, touch).apply { setMargins(dp(12), 0, dp(12), dp(6)) })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isVisible = false }
        val body = FrameLayout(this)
        engineView = components.engine.createView(this, null).apply { onCreate(); setActivityContext(this@BrowseSpaceActivity) }
        body.addView(engineView.asView().apply { importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS })
        empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Chrome.color(context, R.color.jian_browser_surface))
            setPadding(dp(32), dp(10), dp(32), dp(10))
            setOnClickListener {
                val tab = group.store.state.selectedTab ?: return@setOnClickListener
                if (tab.engineState.crashed) group.actions.crashRecovery.invoke(listOf(tab.id))
                else {
                    address.requestFocus()
                    getSystemService(InputMethodManager::class.java).showSoftInput(address, 0)
                }
            }
        }
        heading = caption("", 22f, R.color.jian_browser_ink).apply { setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER }
        subtitle = caption("", 14f).apply { gravity = Gravity.CENTER; maxWidth = dp(368); setLineSpacing(dp(3).toFloat(), 1f) }
        empty.addView(heading)
        empty.addView(subtitle, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        body.addView(empty, MATCH_PARENT, MATCH_PARENT)
        body.addView(progress, MATCH_PARENT, dp(3))
        root.addView(body, LayoutParams(MATCH_PARENT, 0, 1f))
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(4)) }
        previous = Chrome.icon(this, R.drawable.jian_chrome_back, getString(R.string.jian_browser_back)) { feature?.onBackPressed() }
        next = Chrome.icon(this, R.drawable.jian_chrome_forward, getString(R.string.jian_browser_forward)) { feature?.onForwardPressed() }
        reload = Chrome.icon(this, R.drawable.jian_chrome_reload, getString(R.string.jian_browser_reload)) {
            if (loading) group.actions.stopLoading() else group.actions.reload()
        }
        count = caption("", 14f, R.color.jian_browser_ink).apply {
            background = Chrome.background(context, 12, Chrome.Tone.Reading)
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener { showSpaceTabs(group, ::preview) }
        }
        val add = Chrome.icon(this, R.drawable.jian_chrome_add, getString(R.string.jian_tabs_new_tab)) { group.add() }
        listOf(previous, next, reload, count, add).forEach { button ->
            bar.addView(FrameLayout(this).apply { addView(button, FrameLayout.LayoutParams(touch, touch, Gravity.CENTER)) }, LayoutParams(0, touch, 1f))
        }
        root.addView(bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }
}
