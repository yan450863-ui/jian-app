package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.tabstray.TabViewHolder
import mozilla.components.browser.tabstray.TabsTrayStyling

class TabListViewHolder(
        itemView: View
) : TabViewHolder(itemView) {
    internal var keepAlive = false
    @VisibleForTesting
    internal val iconView: ImageView? = itemView.findViewById(R.id.mozac_browser_tabstray_icon)
    @VisibleForTesting
    internal val titleView: TextView = itemView.findViewById(R.id.mozac_browser_tabstray_title)
    @VisibleForTesting
    internal val closeView: AppCompatImageButton = itemView.findViewById(R.id.mozac_browser_tabstray_close)

    override var tab: TabSessionState? = null

    @VisibleForTesting
    internal var styling: TabsTrayStyling? = null

    override fun bind(
        tab: TabSessionState,
        isSelected: Boolean,
        styling: TabsTrayStyling,
        delegate: mozilla.components.browser.tabstray.TabsTray.Delegate
    ) {
        this.tab = tab
        this.styling = styling

        val title = if (tab.content.url == "about:homepage") {
            itemView.context.getString(R.string.homepage_title)
        } else if (tab.content.title.isNotEmpty()) {
            tab.content.title
        } else {
            tab.content.url
        }

        titleView.text = title
        closeView.labelForTab(title)

        itemView.setOnClickListener {
            delegate.onTabSelected(tab)
        }

        closeView.setOnClickListener {
            delegate.onTabClosed(tab)
        }

        updateSelectedTabIndicator(isSelected)

        iconView?.apply {
            val bitmap = tab.content.icon
            if (bitmap != null) {
                imageTintList = null
                setImageBitmap(bitmap)
            } else {
                setImageResource(if (tab.content.private) R.drawable.ic_incognito else R.drawable.ic_tabs)
                imageTintList = ColorStateList.valueOf(context.getColor(tabGroupInk(tab.content.private)))
            }
        }
    }

    override fun updateSelectedTabIndicator(showAsSelected: Boolean) {
        itemView.isSelected = showAsSelected
        styleTabEntry(itemView, titleView, closeView, tab?.content?.private == true, showAsSelected, keepAlive)
    }
}

internal fun tabGroupFill(isPrivate: Boolean) =
    if (isPrivate) R.color.jian_browser_private_fill else R.color.jian_browser_system_fill

internal fun tabGroupInk(isPrivate: Boolean) =
    if (isPrivate) R.color.jian_browser_private_ink else R.color.jian_browser_system_ink

internal fun AppCompatImageButton.labelForTab(title: String) {
    val label = context.getString(R.string.jian_tabs_close_named, title)
    contentDescription = label
    tooltipText = label
}

internal fun View.bindTabDetail(siteName: String?, task: Boolean, suspended: Boolean) {
    val site = findViewById<TextView>(R.id.jian_tab_site) ?: return
    val title = findViewById<TextView>(R.id.mozac_browser_tabstray_title)
    val detail = when {
        task -> context.getString(R.string.jian_ecosystem_task_active)
        suspended && siteName != null -> context.getString(R.string.jian_tabs_suspended_site, siteName)
        suspended -> context.getString(R.string.jian_tabs_suspended)
        else -> siteName
    }
    site.text = detail
    site.ellipsize = if (suspended && !task) TextUtils.TruncateAt.END else TextUtils.TruncateAt.MIDDLE
    site.setTextColor(context.getColor(if (task) R.color.jian_browser_system_ink else R.color.jian_browser_muted))
    site.isVisible = detail != null
    title.maxLines = if (detail == null) 2 else 1
    val description = detail?.let { context.getString(R.string.jian_tabs_title_with_site, title.text, it) }
    title.contentDescription = if (suspended && !task && description != null) {
        context.getString(R.string.jian_tabs_suspended_description, description)
    } else description
    (if (suspended && !task) siteName?.let { context.getString(R.string.jian_tabs_title_with_site, title.text, it) } else description)
        ?.let { findViewById<AppCompatImageButton>(R.id.mozac_browser_tabstray_close).labelForTab(it) }
}

internal fun styleTabEntry(background: View, title: TextView, close: AppCompatImageButton, isPrivate: Boolean,
    selected: Boolean, keepAlive: Boolean = false) {
    val context = background.context
    val fill = context.getColor(if (selected) tabGroupFill(isPrivate) else R.color.jian_browser_surface)
    if (keepAlive && !isPrivate) {
        background.background = GradientDrawable().apply {
            setColor(fill)
            setStroke((2 * background.resources.displayMetrics.density).toInt().coerceAtLeast(1),
                context.getColor(R.color.jian_tab_keep_alive_outline))
            cornerRadius = 8 * background.resources.displayMetrics.density
        }
    } else background.setBackgroundColor(fill)
    title.setTextColor(context.getColor(if (selected) tabGroupInk(isPrivate) else R.color.jian_browser_ink))
    title.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    close.imageTintList = ColorStateList.valueOf(context.getColor(tabGroupInk(isPrivate)))
}
