package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.Dimension
import androidx.annotation.Dimension.Companion.DP
import androidx.annotation.VisibleForTesting
import androidx.appcompat.widget.AppCompatImageButton
import androidx.constraintlayout.widget.ConstraintLayout
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.card.MaterialCardView
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.tabstray.TabViewHolder
import mozilla.components.browser.tabstray.TabsTrayStyling
import mozilla.components.browser.tabstray.thumbnail.TabThumbnailView
import mozilla.components.concept.base.images.ImageLoadRequest
import mozilla.components.concept.base.images.ImageLoader
import mozilla.components.support.ktx.android.util.dpToPx

class TabGridViewHolder(
        itemView: View,
        private val thumbnailLoader: ImageLoader? = null
) : TabViewHolder(itemView) {
    @VisibleForTesting
    internal val iconView: ImageView? = itemView.findViewById(R.id.mozac_browser_tabstray_icon)
    @VisibleForTesting
    internal val titleView: TextView = itemView.findViewById(R.id.mozac_browser_tabstray_title)
    @VisibleForTesting
    internal val tabBackground: ConstraintLayout = itemView.findViewById(R.id.tab_grid_item)
    @VisibleForTesting
    internal val closeView: AppCompatImageButton = itemView.findViewById(R.id.mozac_browser_tabstray_close)

    private val thumbnailView: TabThumbnailView = itemView.findViewById(R.id.mozac_browser_tabstray_thumbnail)
    private val card: MaterialCardView = itemView.findViewById(R.id.jian_tab_grid_card)
    internal var keepAlive = false

    override var tab: TabSessionState? = null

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

        val home = tab.content.url == "about:homepage"
        thumbnailView.visibility = if (home) View.GONE else View.VISIBLE
        itemView.findViewById<ImageView>(R.id.default_tab_thumbnail).apply {
            setImageResource(if (home) R.drawable.ic_home else R.drawable.mozac_ic_globe_24)
            scaleType = if (home) ImageView.ScaleType.CENTER else ImageView.ScaleType.CENTER_INSIDE
        }
        if (!home && thumbnailLoader != null) {
            val target = if (itemView.resources.getBoolean(R.bool.jian_wide_window)) 240 else THUMBNAIL_SIZE
            val thumbnailSize = target.dpToPx(thumbnailView.context.resources.displayMetrics)
            thumbnailLoader.loadIntoView(
                thumbnailView,
                ImageLoadRequest(id = tab.id, size = thumbnailSize, false)
            )
        }
    }

    @VisibleForTesting
    internal var styling: TabsTrayStyling? = null

    override fun updateSelectedTabIndicator(showAsSelected: Boolean) {
        val isPrivate = tab?.content?.private == true
        itemView.isSelected = showAsSelected
        styleTabEntry(tabBackground, titleView, closeView, isPrivate, showAsSelected)
        card.strokeColor = card.context.getColor(when {
            keepAlive && !isPrivate -> R.color.jian_tab_keep_alive_outline
            showAsSelected -> tabGroupInk(isPrivate)
            else -> R.color.jian_browser_menu_divider
        })
        card.strokeWidth = (if (showAsSelected || keepAlive && !isPrivate) 2 else 1).dpToPx(card.resources.displayMetrics)
    }

    companion object {
        @Dimension(unit = DP) private const val THUMBNAIL_SIZE = 100
    }
}
