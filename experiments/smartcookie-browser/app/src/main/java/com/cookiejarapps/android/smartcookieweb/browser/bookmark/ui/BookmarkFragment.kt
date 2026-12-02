package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Intent
import android.content.DialogInterface
import android.database.SQLException
import android.os.Bundle
import android.os.Parcelable
import android.view.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.browser.BookmarkSortType
import com.cookiejarapps.android.smartcookieweb.browser.BrowserBottomSheet
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutDatabase
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutEntity
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentBookmarkBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab

class BookmarkFragment : BrowserBottomSheet(), BookmarkAdapter.OnBookmarkRecyclerListener, PathView.OnPathViewClickListener {
    override val isSheetPrivate: Boolean
        get() = when (val host = requireActivity()) {
            is BrowserActivity -> host.isJianPrivateMode
            is SettingsActivity -> host.privateMode
            else -> true
        }

    private var _binding: FragmentBookmarkBinding? = null
    private val binding get() = _binding!!

    private val root: BookmarkFolderItem
        get() = manager.root

    private lateinit var pathAdapter: PathViewAdapter<BookmarkPath>

    private lateinit var adapter: BookmarkAdapter
    private lateinit var manager: BookmarkManager
    private lateinit var currentFolder: BookmarkFolderItem
    private var reorderTouch: Touch? = null
    private val scrollByFolder = mutableMapOf<Long, Parcelable>()

    private val sortType get() = BookmarkSortType.entries.getOrElse(UserPreferences(requireContext()).bookmarkSortType) {
        BookmarkSortType.MANUAL
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentBookmarkBinding.inflate(inflater, container, false)
        val view = binding.root

        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activity = requireActivity()

        val recyclerView = binding.recyclerView
        val breadCrumbsView = binding.pathView

        binding.toolBar.apply {
            inflateMenu(R.menu.bookmark_menu)
            val ink = context.getColor(R.color.jian_browser_library_ink)
            setNavigationOnClickListener { if (!handleSheetBack()) dismiss() }
            for (index in 0 until menu.size()) {
                menu.getItem(index).iconTintList = android.content.res.ColorStateList.valueOf(ink)
            }
            overflowIcon = overflowIcon?.mutate()?.apply { setTint(ink) }
        }

        binding.toolBar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.sortBookmarks -> pickSort()
                R.id.addBookmark -> addBookmark()
                R.id.addFolder -> {
                    AddBookmarkFolderDialog(activity, manager, getString(R.string.new_folder_name), currentFolder)
                        .setOnClickListener { _, _ -> refreshRows() }
                        .show()
                }
            }
            true
        }
        binding.bookmarksEmptyAdd.setOnClickListener { addBookmark() }


        val layoutManager = LinearLayoutManager(context)
        layoutManager.stackFromEnd = UserPreferences(requireContext()).stackFromBottom
        recyclerView.layoutManager = layoutManager
        reorderTouch = Touch(recyclerView).also { it.helper.attachToRecyclerView(recyclerView) }

        manager = BookmarkManager.getInstance(activity)

        pathAdapter = PathViewAdapter(activity, breadCrumbsView)
        breadCrumbsView.adapter = pathAdapter

        val basePos = savedInstanceState?.getLong(FOLDER_ID, -1L)
            ?.takeIf { it >= 0 }
            ?.let { manager[it] as? BookmarkFolderItem } ?: getFirstPosition()

        addAllFolderPaths(basePos)
        breadCrumbsView.listener = this

        setList(basePos)
    }

    private fun addBookmark() {
        val page = components.store.state.selectedTab?.content?.takeUnless { it.private }
        AddBookmarkSiteDialog(requireActivity(), manager, currentFolder, page?.title.orEmpty(), page?.url.orEmpty())
            .setOnClickListener { _, _ -> refreshRows() }
            .show()
    }

    override fun minimumHalfBodyHeight(): Int {
        val ui = binding
        val pathHeight = if (ui.subBar.isVisible) ui.subBar.measuredHeight else 0
        val minimumRowHeight = resources.getDimensionPixelSize(R.dimen.item_height)
        return pathHeight + halfSheetListHeight(ui.recyclerView, ui.bookmarksEmpty, minimumRowHeight)
    }

    override fun handleSheetBack(): Boolean {
        val parent = currentFolder.parent ?: return false
        setList(parent)
        pathAdapter.select((pathAdapter.selectedItem - 1).coerceAtLeast(0))
        binding.subBar.setExpanded(true, false)
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::currentFolder.isInitialized) outState.putLong(FOLDER_ID, currentFolder.id)
    }

    override fun onPathItemClick(position: Int) {
        val target = pathAdapter.crumbs.getOrNull(position)?.folder ?: return
        if (target === currentFolder) return
        setList(target)
        pathAdapter.select(position)
    }

    private fun setList(folder: BookmarkFolderItem) {
        val rows = binding.recyclerView
        val hadFolder = ::currentFolder.isInitialized && rows.adapter != null
        val layout = rows.layoutManager as LinearLayoutManager
        if (hadFolder && currentFolder !== folder && adapter.itemCount > 0) {
            layout.onSaveInstanceState()?.let { scrollByFolder[currentFolder.id] = it }
        }
        currentFolder = folder
        val atRoot = folder.parent == null
        binding.toolBar.title = getPath(folder).title
        val icon = if (atRoot) R.drawable.jian_chrome_down else R.drawable.jian_chrome_back
        val context = requireContext()
        binding.toolBar.navigationIcon = ContextCompat.getDrawable(context, icon)?.mutate()
            ?.apply { setTint(context.getColor(R.color.jian_browser_library_ink)) }
        binding.toolBar.setNavigationContentDescription(if (atRoot) R.string.jian_bookmarks_dismiss else R.string.jian_browser_back)
        binding.subBar.isVisible = !atRoot
        refreshRows(keepScroll = false)
        val savedScroll = scrollByFolder[folder.id]
        if (savedScroll != null) {
            layout.onRestoreInstanceState(savedScroll)
        } else if (hadFolder && adapter.itemCount > 0) {
            layout.scrollToPosition(if (layout.stackFromEnd) adapter.itemCount - 1 else 0)
        }
    }

    override fun onRecyclerItemClicked(v: View, position: Int) {
        when (val item = adapter.items.getOrNull(position) ?: return) {
            is BookmarkSiteItem -> {
                sendUrl(item.url, OpenTarget.Current)
            }
            is BookmarkFolderItem -> {
                setList(item)
                pathAdapter.addItem(getPath(item))
                binding.subBar.setExpanded(true, false)
            }
            else -> throw IllegalStateException()
        }
    }

    override fun onRecyclerItemLongClicked(v: View, position: Int): Boolean {
        val list = _binding?.recyclerView ?: return false
        val touch = reorderTouch ?: return false
        if (sortType != BookmarkSortType.MANUAL || !v.isInTouchMode || !v.isPressed) return false
        val holder = list.findContainingViewHolder(v) ?: return false
        if (holder.bindingAdapter !== adapter || holder.bindingAdapterPosition != position) return false
        return touch.startDrag(holder)
    }

    override fun onIconClick(v: View, position: Int) {
        val item = adapter[position]
        if (item is BookmarkSiteItem) {
            onShowMenu(v, position)
        }
    }

    override fun onShowMenu(v: View, position: Int) {
        showContextMenu(v, position)
    }

    private fun sendUrl(url: String?, target: OpenTarget) {
        if (url.isNullOrBlank()) return
        val host = requireActivity()
        if (host !is BrowserActivity && (host !is SettingsActivity || host.privateMode)) return
        if (target == OpenTarget.Background) {
            components.tabsUseCases.addTab(url, selectTab = false, private = isSheetPrivate)
            return
        }
        val newTab = target == OpenTarget.New
        dismiss()
        when (host) {
            is BrowserActivity -> host.openJianPage(url, newTab)
            is SettingsActivity -> host.openBookmarkInBrowser(url, newTab)
        }
    }

    private fun refreshRows(keepScroll: Boolean = true) {
        val ui = _binding ?: return
        val rows = ui.recyclerView
        val layout = rows.layoutManager ?: return
        val scroll = if (keepScroll && rows.adapter != null) layout.onSaveInstanceState() else null
        val sort = sortType
        val items = currentFolder.itemList.toMutableList()
        adapter = BookmarkAdapter(requireContext(), items, this)
        if (sort != BookmarkSortType.MANUAL) adapter.sortBookmarks(sort)
        rows.adapter = adapter
        if (scroll != null && items.isNotEmpty()) layout.onRestoreInstanceState(scroll)
        val empty = items.isEmpty()
        if (ui.bookmarksEmpty.isVisible != empty) {
            ui.bookmarksEmpty.isVisible = empty
            scheduleViewportUpdate()
        }
    }

    private fun pickSort() {
        val labels = arrayOf(R.string.jian_bookmarks_sort_manual, R.string.sort_a_z, R.string.sort_z_a)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sort)
            .setSingleChoiceItems(labels.map(::getString).toTypedArray(), sortType.ordinal) { dialog, index ->
                UserPreferences(requireContext()).bookmarkSortType = index
                refreshRows(keepScroll = false)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showContextMenu(v: View, index: Int) {
        val ui = _binding ?: return
        val activity = requireActivity()

        val menu = PopupMenu(activity, v, Gravity.END)
        val inflater = menu.menuInflater

        val rows = adapter
        val bookmarkItem = rows.items.getOrNull(index) ?: return
        inflater.inflate(if (bookmarkItem is BookmarkSiteItem) R.menu.bookmark_site_menu else R.menu.bookmark_folder_menu, menu.menu)
        val folder = currentFolder
        val manualOrder = if (sortType == BookmarkSortType.MANUAL && reorderTouch?.canReorder() == true) {
            rows.items.toList()
        } else null
        menu.menu.findItem(R.id.bookmarkMoveUp).isVisible = manualOrder != null && index > 0
        menu.menu.findItem(R.id.bookmarkMoveDown).isVisible = manualOrder != null && index < manualOrder.lastIndex

        menu.setOnMenuItemClickListener { item ->
            if (_binding !== ui || currentFolder !== folder) return@setOnMenuItemClickListener true
            val offset = when (item.itemId) {
                R.id.bookmarkMoveUp -> -1
                R.id.bookmarkMoveDown -> 1
                else -> 0
            }
            if (offset != 0) {
                if (manualOrder != null) moveBookmarkOnePlace(ui, folder, rows, manualOrder, index, offset)
            } else if (folder.itemList.any { it === bookmarkItem }) {
                onContextMenuClick(item.itemId, bookmarkItem, folder)
            }
            true
        }
        menu.show()
    }

    private fun moveBookmarkOnePlace(
        ui: FragmentBookmarkBinding,
        folder: BookmarkFolderItem,
        rows: BookmarkAdapter,
        original: List<BookmarkItem>,
        from: Int,
        offset: Int,
    ) {
        val destination = from + offset
        if (destination !in original.indices) return
        if (sortType != BookmarkSortType.MANUAL || reorderTouch?.canReorder() != true ||
            ui.recyclerView.adapter !== rows || rows.items != original
        ) {
            Snackbar.make(ui.coordinator, R.string.jian_bookmark_reorder_failed, Snackbar.LENGTH_LONG).show()
            return
        }

        val reordered = original.toMutableList().apply { add(destination, removeAt(from)) }
        if (!manager.reorderAndSave(folder, original, reordered)) {
            if (folder.itemList != original) refreshRows()
            Snackbar.make(ui.coordinator, R.string.jian_bookmark_reorder_failed, Snackbar.LENGTH_LONG).show()
            return
        }

        rows.move(from, destination)
        ui.recyclerView.scrollToPosition(destination)
        Snackbar.make(ui.coordinator, getString(R.string.jian_bookmark_moved_to_position, destination + 1), Snackbar.LENGTH_SHORT).show()
    }

    private fun onContextMenuClick(id: Int, item: BookmarkItem, folder: BookmarkFolderItem) {
        val activity = requireActivity()

        when (id) {
            R.id.open -> sendUrl((item as BookmarkSiteItem).url, OpenTarget.Current)
            R.id.openNew -> sendUrl((item as BookmarkSiteItem).url, OpenTarget.New)
            R.id.openBg -> sendUrl((item as BookmarkSiteItem).url, OpenTarget.Background)
            R.id.share -> {
                val bookmark = item as BookmarkSiteItem
                val shareIntent = Intent(Intent.ACTION_SEND)
                shareIntent.type = "text/plain"
                if (bookmark.title != "") {
                    shareIntent.putExtra(Intent.EXTRA_SUBJECT, bookmark.title)
                }
                shareIntent.putExtra(Intent.EXTRA_TEXT, bookmark.url)
                ContextCompat.startActivity(
                        requireContext(),
                        Intent.createChooser(
                                shareIntent,
                                requireContext().resources.getString(R.string.mozac_selection_context_menu_share)
                        ).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        null
                )
            }
            R.id.addShortcut -> if (item is BookmarkSiteItem) saveQuickAccess(item)
            R.id.editBookmark -> if (item is BookmarkSiteItem) {
                AddBookmarkSiteDialog(activity, manager, item)
                    .setOnClickListener { _, _ -> refreshRows() }
                    .show()
            } else if (item is BookmarkFolderItem) {
                AddBookmarkFolderDialog(activity, manager, item)
                    .setOnClickListener { _, _ -> refreshRows() }
                    .show()
            }
            R.id.moveBookmark -> BookmarkFoldersDialog(activity, manager)
                .setTitle(R.string.move_bookmark)
                .setCurrentFolder(folder, item)
                .setOnFolderSelectedListener { destination ->
                    if (manager.moveAndSave(folder, destination, item)) {
                        refreshRows()
                    } else {
                        _binding?.coordinator?.let {
                            Snackbar.make(it, R.string.jian_bookmark_move_failed, Snackbar.LENGTH_LONG).show()
                        }
                    }
                    false
                }
                .show()
            R.id.deleteBookmark -> confirmDelete(item, folder)
        }
    }

    private fun confirmDelete(item: BookmarkItem, folder: BookmarkFolderItem) {
        val context = requireContext()
        val isFolder = item is BookmarkFolderItem
        val name = item.title?.takeIf { it.isNotBlank() } ?: when (item) {
            is BookmarkSiteItem -> item.url.ifBlank { getString(R.string.jian_bookmark_untitled) }
            else -> getString(R.string.jian_bookmark_folder_untitled)
        }
        val message = if (item is BookmarkFolderItem && item.itemList.isNotEmpty()) {
            getString(R.string.jian_bookmark_delete_folder_contents, name)
        } else name
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (isFolder) R.string.delete_folder else R.string.delete_bookmark)
            .setMessage(message)
            .setPositiveButton(R.string.jian_bookmark_delete, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            if (manager.removeAndSave(folder, item)) {
                dialog.dismiss()
                refreshRows()
            } else {
                dialog.setMessage("$message\n\n${context.getString(R.string.jian_bookmark_delete_failed)}")
                dialog.findViewById<View>(android.R.id.message)?.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        }
    }

    private fun saveQuickAccess(bookmark: BookmarkSiteItem) {
        val ui = binding
        val database = ShortcutDatabase.get(requireContext())
        val shortcut = ShortcutEntity(url = bookmark.url, title = bookmark.title)
        viewLifecycleOwner.lifecycleScope.launch {
            val message = try {
                val added = withContext(Dispatchers.IO) {
                    !shortcut.url.isNullOrBlank() && database.shortcutDao().insertIfAbsent(shortcut)
                }
                when {
                    shortcut.url.isNullOrBlank() -> R.string.jian_browser_quick_access_failed
                    added -> R.string.jian_browser_quick_access_saved
                    else -> R.string.jian_browser_quick_access_exists
                }
            } catch (_: SQLException) {
                R.string.jian_browser_quick_access_failed
            }
            if (_binding === ui && ui.coordinator.isAttachedToWindow) {
                Snackbar.make(ui.coordinator, message, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    override fun onSelectionStateChange(items: Int) {
    }

    override fun onDestroyView() {
        val touch = reorderTouch
        reorderTouch = null
        touch?.helper?.attachToRecyclerView(null)
        _binding?.recyclerView?.adapter = null
        scrollByFolder.clear()
        super.onDestroyView()
        if (::currentFolder.isInitialized && UserPreferences(requireContext()).bookmarkFolder) {
            UserPreferences(requireContext()).bookmarkFolderId = currentFolder.id
        }
        _binding = null
    }

    private class Reorder(val folder: BookmarkFolderItem, val rows: BookmarkAdapter, val original: List<BookmarkItem>)

    private inner class Touch(private val list: BookmarkRecyclerView) : ItemTouchHelper.Callback() {
        val helper = ItemTouchHelper(this)
        private var drag: Reorder? = null
        private var restoring: BookmarkAdapter? = null

        fun canReorder(): Boolean = drag == null && restoring !== adapter

        fun startDrag(holder: RecyclerView.ViewHolder): Boolean {
            if (!canReorder() || holder.itemView.parent !== list) return false
            helper.startDrag(holder)
            return drag != null
        }

        override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
            return makeFlag(ItemTouchHelper.ACTION_STATE_DRAG, ItemTouchHelper.DOWN or ItemTouchHelper.UP)
        }

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (reorderTouch !== this) return
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                if (viewHolder?.bindingAdapter === adapter && restoring !== adapter && sortType == BookmarkSortType.MANUAL) {
                    drag = Reorder(currentFolder, adapter, adapter.items.toList())
                }
                return
            }
            val order = drag ?: return
            drag = null
            if (order.rows !== list.adapter || order.folder !== currentFolder || order.rows.items == order.original) return

            val released = list.isReleasingTouch
            if (released && manager.reorderAndSave(order.folder, order.original, order.rows.items)) return
            restoring = order.rows
            list.post {
                restoring = null
                val ui = _binding ?: return@post
                if (reorderTouch !== this || order.rows !== list.adapter || order.folder !== currentFolder) return@post
                refreshRows()
                if (released) Snackbar.make(ui.coordinator, R.string.jian_bookmark_reorder_failed, Snackbar.LENGTH_LONG).show()
            }
        }

        override fun onMove(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val order = drag ?: return false
            if (order.rows !== list.adapter || viewHolder.bindingAdapter !== order.rows || target.bindingAdapter !== order.rows) return false
            val from = viewHolder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from == to || from !in order.rows.items.indices || to !in order.rows.items.indices) return false
            order.rows.move(from, to)
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

        override fun isLongPressDragEnabled() = false
    }

    private enum class OpenTarget { Current, New, Background }

    private companion object {
        const val FOLDER_ID = "jian_bookmark_folder"
    }

    private fun getFirstPosition(): BookmarkFolderItem {
        var id = -1L
        if (UserPreferences(requireContext()).bookmarkFolder  || id > 0) {
            if (id < 1) {
                id = UserPreferences(requireContext()).bookmarkFolderId
            }
            val item = manager[id]
            if (item is BookmarkFolderItem) {
                return item
            }
        }
        return root
    }

    private fun getPath(folder: BookmarkFolderItem): BookmarkPath {
        val title = if (folder.parent == null) getString(R.string.action_bookmarks)
            else folder.title?.takeIf { it.isNotBlank() } ?: getString(R.string.jian_bookmark_folder_untitled)
        return BookmarkPath(folder, title)
    }

    private fun addAllFolderPaths(target: BookmarkFolderItem) {
        val parent = target.parent
        if(parent != null){
            addAllFolderPaths(parent)
        }
        pathAdapter.addItem(getPath(target))
    }

    private class BookmarkPath(val folder: BookmarkFolderItem, override val title: String) : PathView.Path {
        override fun equals(other: Any?): Boolean {
            return other is BookmarkPath && other.folder == folder
        }

        override fun hashCode(): Int {
            return folder.hashCode()
        }
    }
}
