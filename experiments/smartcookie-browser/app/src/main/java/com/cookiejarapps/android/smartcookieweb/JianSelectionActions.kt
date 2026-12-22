package com.cookiejarapps.android.smartcookieweb

import com.cookiejarapps.android.smartcookieweb.ext.components
import android.net.Uri
import android.util.Patterns
import mozilla.components.concept.engine.selection.SelectionActionDelegate

internal class JianSelectionActions(
    private val activity: BrowserActivity,
    private val standard: SelectionActionDelegate
) : SelectionActionDelegate by standard {
    private val translate = "jian.translate"
    private val open = "jian.openTab"
    private val background = "jian.background"

    private fun link(text: String): String? {
        val value = text.trim()
        if (value.length !in 3..4096 || value.any { it.isWhitespace() || it.isISOControl() }) return null
        val url = if ("://" in value) value else "https://$value"
        val parsed = Uri.parse(url)
        if (parsed.scheme?.lowercase() !in listOf("http", "https") || parsed.userInfo != null ||
            !Patterns.WEB_URL.matcher(url).matches()) return null
        return url
    }

    override fun getAllActions() = standard.getAllActions() + arrayOf(open, translate, background)
    override fun sortedActions(actions: Array<String>): Array<String> {
        val base = standard.sortedActions(actions.filterNot { it in setOf(open, translate, background) }.toTypedArray()).toMutableList()
        base.addAll(minOf(1, base.size), listOf(open, translate, background))
        return base.toTypedArray()
    }
    override fun isActionAvailable(id: String, selectedText: String) = when (id) {
        translate -> selectedText.isNotBlank() && selectedText.length <= 5000
        open, background -> link(selectedText) != null
        else -> standard.isActionAvailable(id, selectedText)
    }
    override fun getActionTitle(id: String): CharSequence? = when (id) {
        translate -> "谷歌翻译"
        open -> "新标签页打开"
        background -> "后台打开"
        else -> standard.getActionTitle(id)
    }
    override fun performAction(id: String, selectedText: String): Boolean {
        when (id) {
            translate -> activity.openJianPage("https://translate.google.com/?sl=auto&tl=zh-CN&op=translate&text=" +
                Uri.encode(selectedText.trim()), true)
            open -> activity.openJianPage(link(selectedText) ?: return false, true)
            background -> activity.components.tabsUseCases.addTab(link(selectedText) ?: return false,
                selectTab = false, private = activity.isJianPrivateMode)
            else -> return standard.performAction(id, selectedText)
        }
        return true
    }
}

