// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.spaces

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.MarginLayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle as Chrome
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle.Tone
import com.cookiejarapps.android.smartcookieweb.ecosystem.BLANK_TASK_URL
import com.cookiejarapps.android.smartcookieweb.ecosystem.showTaskPreview
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.lib.state.ext.flow

internal data class SpaceStyle(val title: Int, val detail: Int, val icon: Int, val tone: Tone)
internal val BrowseSpace.style get() = when (this) {
    BrowseSpace.GENERAL -> SpaceStyle(R.string.jian_space_general, R.string.jian_space_general_desc, R.drawable.ic_home, Tone.Reading)
    BrowseSpace.AI -> SpaceStyle(R.string.jian_space_ai, R.string.jian_space_ai_desc, R.drawable.jian_chrome_spaces, Tone.Extension)
    BrowseSpace.PERSONAL -> SpaceStyle(R.string.jian_space_personal, R.string.jian_space_personal_desc, R.drawable.jian_chrome_bookmark, Tone.Download)
    BrowseSpace.WORK -> SpaceStyle(R.string.jian_space_work, R.string.jian_space_work_desc, R.drawable.jian_chrome_toolbox, Tone.Library)
    BrowseSpace.TEMPORARY -> SpaceStyle(R.string.jian_space_temp, R.string.jian_space_temp_desc, R.drawable.jian_chrome_private, Tone.Private)
}

internal fun Context.dp(value: Int) = Chrome.dp(this, value)
internal fun Context.caption(value: String, size: Float = 13f, color: Int = R.color.jian_browser_muted) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(Chrome.color(context, color))
}

internal fun BrowserActivity.showBrowseSpaces() {
    chooseSpace(BrowseSpace.GENERAL) { space ->
        if (space != BrowseSpace.GENERAL) startActivity(Intent(this, BrowseSpaceActivity::class.java).putExtra("space", space.key))
    }
}

/** Reserve a row outside the page while a task is active, so the site cannot cover the handoff. */
internal fun BrowserActivity.bindSpaceTaskBar(nav: NavController, showGeneral: (String) -> Unit) {
    val app = components
    val bridge = app.ecosystemPageRead
    val height = dp(48)
    val bar = caption("", 14f, R.color.jian_browser_extension_ink).apply {
        gravity = Gravity.CENTER
        isVisible = false
        isFocusable = true
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        background = Chrome.background(context, 0, Tone.Extension)
        accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    binding.root.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, height, Gravity.TOP))
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            combine(bridge.taskTab, app.store.flow(), nav.currentBackStackEntryFlow) { id, state, entry ->
                val page = state.selectedTab?.content
                id?.takeIf { (entry.destination.id == R.id.homeFragment || entry.destination.id == R.id.browserFragment) &&
                    page?.private != true && page?.fullScreen != true && !isInPictureInPictureMode }
            }.distinctUntilChanged().collect { id ->
                bar.isVisible = id != null
                binding.container.updateLayoutParams<MarginLayoutParams> { topMargin = if (id == null) 0 else height }
                if (id == null) return@collect
                val ai = app.taskStore === app.spaces.ai.store
                val space = if (ai) BrowseSpace.AI else BrowseSpace.GENERAL
                bar.text = getString(R.string.jian_space_task_bar, getString(space.style.title))
                bar.setOnClickListener {
                    if (bridge.taskTab.value != id) return@setOnClickListener
                    if (!ai) showGeneral(id) else showTaskPreview(id) {
                        app.spaces.ai.select(id)
                        startActivity(Intent(this@bindSpaceTaskBar, BrowseSpaceActivity::class.java).putExtra("space", space.key))
                    }
                }
            }
        }
    }
}

internal fun AppCompatActivity.chooseSpace(current: BrowseSpace, choose: (BrowseSpace) -> Unit) {
    val list = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(4))
    }
    val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.jian_spaces)
        .setView(ScrollView(this).apply { addView(list) }).setNegativeButton(R.string.jian_space_cancel, null).create()
    val spaces = components.spaces
    BrowseSpace.entries.forEach { space ->
        val style = space.style
        val count = if (space == BrowseSpace.GENERAL) components.store.state.tabs.count {
            !it.content.private && it.id != components.ecosystemPageRead.temporaryTabId
        } else spaces.count(space)
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = Chrome.background(context, 16)
            isSelected = space == current
            isFocusable = true
            setOnClickListener { dialog.dismiss(); if (current != space) choose(space) }
        }
        val title = caption(getString(style.title), 16f, R.color.jian_browser_ink).apply {
            setTypeface(typeface, Typeface.BOLD)
        }
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(caption(getString(style.detail)))
            setPadding(dp(10), 0, dp(4), 0)
        }
        row.addView(android.widget.ImageView(this).apply {
            setImageDrawable(Chrome.badge(context, style.icon, style.tone, true, true, 20, space == current))
        }, LayoutParams(dp(32), dp(32)))
        row.addView(labels, LayoutParams(0, WRAP_CONTENT, 1f))
        val status = if (space == current) getString(R.string.jian_space_selected) + "\n" else ""
        row.addView(caption(status + getString(R.string.jian_space_count, count), 12f,
            if (space == current) R.color.jian_browser_focus else R.color.jian_browser_muted).apply { gravity = Gravity.END })
        list.addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    list.addView(caption(getString(R.string.jian_space_hint)).apply { setPadding(dp(12), dp(10), dp(12), dp(4)) })
    dialog.show()
}

internal fun BrowseSpaceActivity.showSpaceTabs(group: BrowseSpaces.Group, takeOver: (String) -> Unit) {
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), 0) }
    val dialog = MaterialAlertDialogBuilder(this).setTitle(group.space.style.title)
        .setView(ScrollView(this).apply { addView(list) })
        .setPositiveButton(R.string.jian_tabs_new_tab) { _, _ -> group.add() }
        .setNegativeButton(R.string.jian_space_cancel, null).create()
    fun render() {
        list.removeAllViews()
        group.taskId?.let { task ->
            list.addView(caption(getString(R.string.jian_space_ai_task), 16f, R.color.jian_browser_extension_ink).apply {
                gravity = Gravity.CENTER
                background = Chrome.background(context, 12, Tone.Extension)
                setOnClickListener { dialog.dismiss(); takeOver(task) }
            }, LayoutParams(MATCH_PARENT, dp(48)))
        }
        group.manualTabs.forEach { tab ->
            val url = tab.content.url.takeUnless { it == BLANK_TASK_URL }.orEmpty()
            val text = tab.content.title.ifBlank { url.ifBlank { getString(R.string.jian_tabs_new_tab) } }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isSelected = tab.id == group.store.state.selectedTabId
                background = Chrome.background(context)
            }
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(12), dp(6), dp(4), dp(6))
                addView(caption(text, 16f, R.color.jian_browser_ink).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                if (url.isNotEmpty() && text != url) addView(caption(url).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                setOnClickListener { dialog.dismiss(); group.select(tab.id) }
            }
            row.addView(labels, LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(Chrome.icon(this, R.drawable.mozac_ic_cross_24, getString(R.string.jian_tabs_close_named, text)) {
                group.close(tab.id)
                if (group.manualTabs.singleOrNull()?.content?.url == BLANK_TASK_URL) dialog.dismiss() else render()
            }, LayoutParams(dp(48), dp(48)))
            list.addView(row)
        }
    }
    render()
    dialog.show()
}

internal fun BrowseSpaceActivity.confirmReset(group: BrowseSpaces.Group) {
    MaterialAlertDialogBuilder(this).setTitle(getString(R.string.jian_space_reset_title, getString(group.space.style.title)))
        .setMessage(R.string.jian_space_reset_text).setNegativeButton(R.string.jian_space_cancel, null)
        .setPositiveButton(R.string.jian_space_clear) { _, _ ->
            val message = when {
                group.taskId != null -> R.string.jian_space_reset_busy
                group.reset() -> R.string.jian_space_reset_ok
                else -> R.string.jian_space_reset_failed
            }
            if (group.manualTabs.isEmpty()) group.add()
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }.show()
}
