package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.BookmarkSortType
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import kotlinx.coroutines.Job
import mozilla.components.browser.icons.IconRequest
import java.util.Locale


open class BookmarkAdapter(
    protected val context: Context,
    list: MutableList<BookmarkItem>,
    private val bookmarkItemListener: OnBookmarkRecyclerListener,
    private val folderPath: ((BookmarkSiteItem) -> String?)? = null,
    private val locatedBookmark: BookmarkSiteItem? = null,
) : ArrayRecyclerAdapter<BookmarkItem, BookmarkAdapter.BookmarkItemHolder>(context, list, null) {

    init {
        setRecyclerListener(object : BookmarkRecyclerViewClickInterface {
            override fun onRecyclerItemClicked(v: View, position: Int) {
                bookmarkItemListener.onRecyclerItemClicked(v, position)
            }

            override fun onRecyclerItemLongClicked(v: View, position: Int): Boolean {
                return bookmarkItemListener.onRecyclerItemLongClicked(v, position)
            }
        })
    }

    override fun onBindViewHolder(holder: BookmarkItemHolder, item: BookmarkItem, position: Int) {
        super.onBindViewHolder(holder, item, position)

        if (item is BookmarkSiteItem && holder is BookmarkSiteHolder) {
            holder.showLocated(item === locatedBookmark)
            val url = item.url
            val secondary = folderPath?.invoke(item) ?: Uri.parse(url).host?.takeIf { it.isNotBlank() } ?: url
            holder.url.text = secondary
            holder.url.isVisible = secondary.isNotBlank() && secondary != holder.title.text.toString()
            holder.iconRequest?.cancel()
            val address = Uri.parse(url)
            val domain = address.host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.")
            val placeholder = siteBadge(domain.ifBlank { holder.title.text.toString() })
            holder.icon.setImageDrawable(placeholder)
            holder.iconRequest = url.takeIf { domain.isNotBlank() && address.scheme in listOf("http", "https") && address.userInfo == null }?.let {
                val favicon = address.buildUpon().path("/favicon.ico").clearQuery().fragment(null).build().toString()
                val resource = IconRequest.Resource(favicon, IconRequest.Resource.Type.FAVICON)
                context.components.icons.loadIntoView(holder.icon, IconRequest(it, resources = listOf(resource)), placeholder, placeholder)
            }
        }
    }

    private fun siteBadge(domain: String): android.graphics.drawable.Drawable {
        val colors = intArrayOf(0xff33669a.toInt(), 0xff267166.toInt(), 0xff92552e.toInt(), 0xff685784.toInt())
        val glyph = domain.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
        val bitmap = android.graphics.Bitmap.createBitmap(80, 80, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = colors[(domain.hashCode() and Int.MAX_VALUE) % colors.size]
            textSize = 62f
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        android.graphics.Canvas(bitmap).drawText(glyph, 40f, 40f - (paint.ascent() + paint.descent()) / 2, paint)
        return android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
    }

    override fun onViewRecycled(holder: BookmarkItemHolder) {
        if (holder is BookmarkSiteHolder) {
            holder.iconRequest?.cancel()
            holder.iconRequest = null
        }
        super.onViewRecycled(holder)
    }

    override fun onCreateViewHolder(inflater: LayoutInflater, parent: ViewGroup?, viewType: Int): BookmarkItemHolder {
        return when (viewType) {
            TYPE_SITE -> BookmarkSiteHolder(inflater.inflate(R.layout.bookmark_item_site, parent, false), this)
            TYPE_FOLDER -> BookmarkItemHolder(inflater.inflate(R.layout.bookmark_item_folder, parent, false), this)
            else -> throw IllegalStateException()
        }
    }

    protected fun onOverflowButtonClick(v: View, position: Int, item: BookmarkItem) {
        val calPosition = searchPosition(position, item)
        if (calPosition < 0){
            return
        }
        bookmarkItemListener.onShowMenu(v, calPosition)
    }

    override fun getItemViewType(position: Int): Int {
        return when (get(position)) {
            is BookmarkSiteItem -> TYPE_SITE
            is BookmarkFolderItem -> TYPE_FOLDER
            else -> throw IllegalStateException()
        }
    }

    class BookmarkSiteHolder(itemView: View, adapter: BookmarkAdapter) : BookmarkItemHolder(itemView, adapter) {
        val url: TextView = itemView.findViewById(R.id.urlTextView)
        var iconRequest: Job? = null
        private val defaultBackground = itemView.background
        private val defaultTypeface = title.typeface
        private val locatedBackground by lazy {
            JianChromeStyle.background(itemView.context, radius = 8, tone = JianChromeStyle.Tone.Library)
        }
        private val locatedTypeface by lazy { Typeface.create(defaultTypeface, Typeface.BOLD) }
        private var located = false

        internal fun showLocated(show: Boolean) {
            if (located == show) return
            located = show
            itemView.background = if (show) locatedBackground else defaultBackground
            title.typeface = if (show) locatedTypeface else defaultTypeface
            ViewCompat.setStateDescription(itemView, if (show) itemView.context.getString(R.string.jian_bookmark_located) else null)
        }
    }

    open class BookmarkItemHolder(itemView: View, adapter: BookmarkAdapter) : ArrayViewHolder<BookmarkItem>(itemView, adapter) {
        val title: TextView = itemView.findViewById(R.id.titleTextView)
        val icon: ImageView = itemView.findViewById(R.id.imageButton)
        val more: ImageButton = itemView.findViewById(R.id.dropdownBookmark)

        init {
            more.setOnClickListener {
                adapter.onOverflowButtonClick(more, bindingAdapterPosition, item)
            }
        }

        override fun setUp(item: BookmarkItem) {
            super.setUp(item)
            val context = itemView.context
            val name = item.title?.takeIf { it.isNotBlank() } ?: when (item) {
                is BookmarkSiteItem -> Uri.parse(item.url).host?.takeIf { it.isNotBlank() }
                    ?: item.url.ifBlank { context.getString(R.string.jian_bookmark_untitled) }
                else -> context.getString(R.string.jian_bookmark_folder_untitled)
            }
            title.text = name
            val menuLabel = context.getString(R.string.jian_bookmark_more_named, name)
            more.contentDescription = menuLabel
            more.tooltipText = menuLabel
        }
    }

    fun sortBookmarks(sortType: BookmarkSortType) {
        when (sortType) {
            BookmarkSortType.A_Z -> items.sortBy { it.title?.lowercase(Locale.getDefault()) }
            BookmarkSortType.Z_A -> items.sortByDescending { it.title?.lowercase(Locale.getDefault()) }
            BookmarkSortType.MANUAL -> {} // Do nothing, keep the manual order
        }
        notifyDataSetChanged()
    }

    interface OnBookmarkRecyclerListener : BookmarkRecyclerViewClickInterface {
        fun onIconClick(v: View, position: Int)

        fun onShowMenu(v: View, position: Int)

        fun onSelectionStateChange(items: Int)
    }

    companion object {
        const val TYPE_SITE = 1
        const val TYPE_FOLDER = 2
    }
}
