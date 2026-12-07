package com.cookiejarapps.android.smartcookieweb.utils

import android.view.Gravity
import android.view.Menu
import android.view.View
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianCleanLink
import com.cookiejarapps.android.smartcookieweb.ext.components
import mozilla.components.browser.state.selector.findCustomTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState

object ToolbarPopupWindow {
    fun show(
        anchor: View,
        customTabId: String?,
        handlePasteAndGo: (String) -> Unit,
        handlePaste: (String) -> Unit,
    ): Boolean {
        if (!anchor.isAttachedToWindow) return false
        val context = anchor.context
        val app = context.components
        val page = app.store.state.toolbarClipboardPage(customTabId) ?: return false
        val cleanUrl = page.url?.let(JianCleanLink::withoutTracking)
        fun clipboardText(): String? = try {
            app.clipboardHandler.text?.takeIf(String::isNotBlank)
        } catch (_: SecurityException) {
            null
        }
        val offeredPaste = if (customTabId == null) clipboardText() else null
        val popup = PopupMenu(context, anchor, Gravity.START)
        fun add(label: Int) = popup.menu.add(Menu.NONE, label, Menu.NONE, label)
        if (page.url != null) add(R.string.copy)
        if (cleanUrl != null) add(R.string.jian_browser_copy_clean_link)
        if (offeredPaste != null) {
            add(R.string.paste)
            add(R.string.paste_and_go)
        }
        if (!popup.menu.hasVisibleItems()) return false
        fun changed() = Toast.makeText(context, R.string.jian_toolbox_action_changed, Toast.LENGTH_SHORT).show()
        popup.setOnMenuItemClickListener { item ->
            if (!anchor.isAttachedToWindow || app.store.state.toolbarClipboardPage(customTabId) != page) {
                changed()
                return@setOnMenuItemClickListener true
            }
            when (item.itemId) {
                R.string.copy -> page.url?.let { context.copyBrowserLink(it, page.privatePage) }
                R.string.jian_browser_copy_clean_link -> cleanUrl?.let { context.copyCleanLink(it, page.privatePage) }
                R.string.paste, R.string.paste_and_go -> {
                    val text = clipboardText()
                    if (text == null || text != offeredPaste) changed()
                    else if (item.itemId == R.string.paste) handlePaste(text)
                    else handlePasteAndGo(text)
                }
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popup.show()
        return true
    }
}

internal data class ToolbarClipboardPage(val id: String, val url: String?, val privatePage: Boolean)

internal fun BrowserState.toolbarClipboardPage(customTabId: String?): ToolbarClipboardPage? {
    val tab = (if (customTabId == null) selectedTab else findCustomTab(customTabId)) ?: return null
    val readerUrl = (tab as? TabSessionState)?.readerState?.takeIf { it.active }?.activeUrl
    val url = readerUrl?.takeIf(String::isNotBlank) ?: tab.content.url
    return ToolbarClipboardPage(tab.id, url.takeIf(String::isNotBlank), tab.content.private)
}
