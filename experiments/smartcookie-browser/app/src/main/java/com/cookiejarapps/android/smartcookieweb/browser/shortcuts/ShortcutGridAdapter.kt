package com.cookiejarapps.android.smartcookieweb.browser.shortcuts

import android.content.Context
import android.content.res.ColorStateList
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.utils.Utils
import kotlinx.coroutines.Job
import mozilla.components.browser.icons.IconRequest
import mozilla.components.support.ktx.android.net.hostWithoutCommonPrefixes

internal class ShortcutGridAdapter(
    private val context: Context,
    private val onOpen: (ShortcutEntity) -> Unit,
    private val onManage: (ShortcutEntity) -> Unit,
    private val onAdd: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val inflater = LayoutInflater.from(context)
    private var shortcuts = emptyList<ShortcutEntity>()
    private var loaded = false
    private var columns = 1
    private val tileCount get() = shortcuts.size + if (loaded) 1 else 0
    private val remainder get() = tileCount % columns
    private val spacerPosition get() = if (remainder == 0) RecyclerView.NO_POSITION else tileCount - remainder

    init {
        setHasStableIds(true)
        stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    fun submitList(items: List<ShortcutEntity>) {
        if (loaded && shortcuts == items) return
        loaded = true
        shortcuts = items
        notifyDataSetChanged()
    }

    fun setColumns(count: Int) {
        if (columns == count) return
        columns = count
        notifyDataSetChanged()
    }

    fun spanSize(position: Int): Int = if (position == spacerPosition) columns - remainder else 2

    override fun getItemCount() = tileCount + if (spacerPosition == RecyclerView.NO_POSITION) 0 else 1

    override fun getItemViewType(position: Int) = when {
        position == spacerPosition -> SPACER
        loaded && position == itemCount - 1 -> ADD
        else -> SHORTCUT
    }

    override fun getItemId(position: Int) = when (getItemViewType(position)) {
        SPACER -> Long.MIN_VALUE
        ADD -> Long.MIN_VALUE + 1
        else -> requireNotNull(shortcutAt(position)).uid.toLong()
    }

    private fun shortcutAt(position: Int): ShortcutEntity? {
        val spacer = spacerPosition
        return when {
            position == spacer -> null
            spacer != RecyclerView.NO_POSITION && position > spacer -> shortcuts.getOrNull(position - 1)
            else -> shortcuts.getOrNull(position)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == SPACER) return SpacerHolder(View(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        return ShortcutHolder(inflater.inflate(R.layout.shortcut_item, parent, false)).apply {
            itemView.background = JianChromeStyle.background(parent.context)
            itemView.isFocusable = true
            if (viewType == ADD) {
                val label = context.getString(R.string.add_shortcut)
                image.setImageResource(R.drawable.jian_chrome_add)
                image.imageTintList = ColorStateList.valueOf(context.getColor(R.color.jian_browser_system_ink))
                image.background = JianChromeStyle.shape(context, context.getColor(R.color.jian_browser_system_fill), 10)
                image.scaleType = ImageView.ScaleType.CENTER
                name.text = label
                itemView.contentDescription = label
                itemView.tooltipText = label
                itemView.setOnClickListener { onAdd() }
                return@apply
            }
            itemView.setOnClickListener {
                shortcutAt(bindingAdapterPosition)?.let(onOpen)
            }
            itemView.setOnLongClickListener {
                val shortcut = shortcutAt(bindingAdapterPosition) ?: return@setOnLongClickListener false
                onManage(shortcut)
                true
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder !is ShortcutHolder || holder.itemViewType == ADD) return
        val shortcut = requireNotNull(shortcutAt(position))
        val url = shortcut.url.orEmpty()
        val iconUrl = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
        val label = shortcut.displayName(context)
        val iconPlaceholder = Utils().createImage(name = getUrlCharacter(iconUrl), context = context)
            .toDrawable(context.resources)
        holder.iconRequest?.cancel()
        holder.image.setImageDrawable(iconPlaceholder)
        holder.iconRequest = if (url.isNotBlank() && UserPreferences(context).loadShortcutIcons) {
            context.components.icons.loadIntoView(
                holder.image,
                IconRequest(iconUrl),
                iconPlaceholder,
                iconPlaceholder
            )
        } else null
        holder.name.text = label
        holder.itemView.contentDescription = label
        holder.itemView.tooltipText = label
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is ShortcutHolder) {
            holder.iconRequest?.cancel()
            holder.iconRequest = null
        }
        super.onViewRecycled(holder)
    }

    private fun getUrlHost(url: String): String {
        val uri = Uri.parse(url)

        val host = uri.hostWithoutCommonPrefixes
        if (!host.isNullOrEmpty()) {
            return host
        }

        val path = uri.path
        if (!path.isNullOrEmpty()) {
            return path
        }

        return url
    }

    private fun getUrlCharacter(url: String): String {
        val snippet = getUrlHost(url)

        snippet.forEach { character ->
            if (character.isLetterOrDigit()) {
                return character.uppercaseChar().toString()
            }
        }

        return "?"
    }

    private class ShortcutHolder(item: View) : RecyclerView.ViewHolder(item) {
        val image = item.findViewById<ImageView>(R.id.shortcut_icon)
        val name = item.findViewById<TextView>(R.id.shortcut_name)
        var iconRequest: Job? = null
    }

    private class SpacerHolder(item: View) : RecyclerView.ViewHolder(item)

    private companion object {
        const val SHORTCUT = 0
        const val SPACER = 1
        const val ADD = 2
    }
}

internal fun ShortcutEntity.displayName(context: Context): String = title?.takeIf { it.isNotBlank() }
    ?: url?.takeIf { it.isNotBlank() }
    ?: context.getString(R.string.jian_home_shortcut_untitled)
