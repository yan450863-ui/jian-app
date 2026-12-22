package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Intent
import android.content.DialogInterface
import android.database.SQLException
import android.os.Bundle
import android.os.Parcelable
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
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
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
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
    override val fullHeight = true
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
    private var searchFolders: Map<BookmarkSiteItem, BookmarkFolderItem>? = null
    private var scrollBeforeSearch: Parcelable? = null
    private var searchStartedHalfExpanded = false
    private var searchActive = false
    private val searching get() = searchActive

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
            menu.findItem(R.id.bookmarkTransfer).isVisible = !isSheetPrivate
            val ink = context.getColor(R.color.jian_browser_library_ink)
            setNavigationOnClickListener {
                if (currentFolder.parent == null && !searching) {
                    menu.performIdentifierAction(R.id.addFolder, 0)
                } else if (!handleSheetBack()) dismiss()
            }
            for (index in 0 until menu.size()) {
                menu.getItem(index).iconTintList = android.content.res.ColorStateList.valueOf(ink)
            }
            overflowIcon = overflowIcon?.mutate()?.apply { setTint(ink) }
        }

        binding.toolBar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.sortBookmarks -> pickSort()
                R.id.bookmarkTransfer -> SettingsActivity.open(activity, SettingsActivity.Section.PersonalCenter)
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
        binding.emptySymbol.background = JianChromeStyle.shape(view.context, view.context.getColor(R.color.jian_browser_library_fill), 18)
        binding.bookmarkSearchInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) openSearch()
        }
        binding.bookmarkSearchInput.doAfterTextChanged { input ->
            binding.bookmarkSearchClear.visibility = if (input.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
            if (searching) refreshRows(keepScroll = false)
        }
        binding.bookmarkSearchInput.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                hideSearchKeyboard()
                true
            }
        }
        binding.bookmarkSearchClear.setOnClickListener {
            binding.bookmarkSearchInput.requestFocus()
            binding.bookmarkSearchInput.text?.clear()
        }
        binding.bookmarkSearchClose.setOnClickListener { closeSearch() }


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

        pathAdapter.setPath(folderPath(basePos))
        breadCrumbsView.listener = this

        setList(basePos)
    }

    override fun onResume() {
        super.onResume()
        // A completed import swaps the bookmark tree while this sheet is in the background.
        if (::currentFolder.isInitialized && !manager.containsFolder(currentFolder)) {
            val folder = manager[currentFolder.id] as? BookmarkFolderItem ?: root
            pathAdapter.setPath(folderPath(folder))
            setList(folder)
        }
    }

    private fun addBookmark() {
        val page = components.store.state.selectedTab?.content?.takeUnless { it.private }
        AddBookmarkSiteDialog(requireActivity(), manager, currentFolder, page?.title.orEmpty(), page?.url.orEmpty())
            .setOnClickListener { _, _ -> refreshRows() }
            .show()
    }

    private fun openSearch() {
        val ui = binding
        if (searching || reorderTouch?.canReorder() != true) return
        searchActive = true
        val layout = ui.recyclerView.layoutManager as LinearLayoutManager
        scrollBeforeSearch = layout.onSaveInstanceState()
        searchStartedHalfExpanded = expandSheetForInput()
        layout.stackFromEnd = false
        ui.bookmarkSearchClose.isVisible = true
        updateNavigation()
        refreshRows(keepScroll = false)
        ui.bookmarkSearchInput.requestFocus()
        ui.bookmarkSearchInput.post {
            if (_binding !== ui || !searching || !ui.bookmarkSearchInput.hasFocus()) return@post
            ui.root.context.getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(ui.bookmarkSearchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideSearchKeyboard() {
        val input = binding.bookmarkSearchInput
        input.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun closeSearch(reveal: BookmarkSiteItem? = null) {
        val ui = binding
        val destination = reveal?.let { ownerOf(it) ?: return }
        if (destination != null) {
            if (currentFolder !== destination) {
                scrollBeforeSearch?.let { scrollByFolder[currentFolder.id] = it }
                currentFolder = destination
            }
            pathAdapter.setPath(folderPath(destination))
        }
        hideSearchKeyboard()
        searchActive = false
        ui.bookmarkSearchClose.isVisible = false
        ui.bookmarkSearchInput.clearFocus()
        ui.bookmarkSearchInput.text?.clear()
        val layout = ui.recyclerView.layoutManager as LinearLayoutManager
        layout.stackFromEnd = UserPreferences(requireContext()).stackFromBottom
        updateNavigation()
        ui.subBar.setExpanded(true, false)
        refreshRows(keepScroll = false, locatedBookmark = reveal)
        if (reveal == null) {
            scrollBeforeSearch?.let(layout::onRestoreInstanceState)
            ui.toolBar.post {
                if (_binding === ui && !searching && !ui.bookmarkSearchInput.isInTouchMode) {
                    ui.toolBar.findViewById<View>(R.id.addBookmark)?.requestFocus()
                }
            }
        } else {
            val destinationRows = adapter
            val position = destinationRows.items.indexOfFirst { it === reveal }
            if (position >= 0) {
                layout.scrollToPositionWithOffset(position, 0)
                ui.recyclerView.doOnNextLayout {
                    if (_binding === ui && adapter === destinationRows && !searching && !it.isInTouchMode &&
                        destinationRows.items.getOrNull(position) === reveal) {
                        ui.recyclerView.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
                    }
                }
            }
        }
        scrollBeforeSearch = null
        if (searchStartedHalfExpanded) restoreHalfSheetAfterInput()
        searchStartedHalfExpanded = false
    }

    override fun minimumHalfBodyHeight(): Int {
        val ui = binding
        val pathHeight = if (ui.subBar.isVisible) ui.subBar.measuredHeight else 0
        val minimumRowHeight = resources.getDimensionPixelSize(R.dimen.item_height)
        return pathHeight + halfSheetListHeight(ui.recyclerView, ui.bookmarksEmpty, minimumRowHeight)
    }

    override fun handleSheetBack(): Boolean {
        if (searching) {
            closeSearch()
            return true
        }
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
        updateNavigation()
        refreshRows(keepScroll = false)
        val savedScroll = scrollByFolder[folder.id]
        if (savedScroll != null) {
            layout.onRestoreInstanceState(savedScroll)
        } else if (hadFolder && adapter.itemCount > 0) {
            layout.scrollToPosition(if (layout.stackFromEnd) adapter.itemCount - 1 else 0)
        }
    }

    private fun updateNavigation() {
        val ui = binding
        val atRoot = currentFolder.parent == null
        val inSearch = searching
        val context = requireContext()
        val ink = context.getColor(R.color.jian_browser_library_ink)
        val showFolder = atRoot && !inSearch
        val icon = if (showFolder) R.drawable.ic_baseline_create_new_folder else R.drawable.jian_chrome_back
        ui.bookmarkFolderTitle.text = getPath(currentFolder).title
        ui.toolBar.navigationIcon = ContextCompat.getDrawable(context, icon)?.mutate()?.apply { setTint(ink) }
        ui.toolBar.setNavigationContentDescription(if (showFolder) R.string.add_folder else R.string.jian_browser_back)
        ui.subBar.isVisible = !atRoot && !inSearch
    }

    private fun displayedItem(view: View, position: Int): BookmarkItem? {
        val rows = _binding?.recyclerView ?: return null
        if (rows.findContainingViewHolder(view)?.bindingAdapter !== adapter) return null
        return adapter.items.getOrNull(position)
    }

    private fun ownerOf(item: BookmarkItem): BookmarkFolderItem? {
        val matches = searchFolders
        val folder = if (matches == null) currentFolder else (item as? BookmarkSiteItem)?.let(matches::get)
        return folder?.takeIf { manager.containsFolder(it) && it.itemList.any { entry -> entry === item } }
    }

    override fun onRecyclerItemClicked(v: View, position: Int) {
        val item = displayedItem(v, position) ?: return
        if (ownerOf(item) == null) return
        when (item) {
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
        if (searching || sortType != BookmarkSortType.MANUAL || !v.isInTouchMode || !v.isPressed) return false
        val holder = list.findContainingViewHolder(v) ?: return false
        if (holder.bindingAdapter !== adapter || holder.bindingAdapterPosition != position) return false
        return touch.startDrag(holder)
    }

    override fun onIconClick(v: View, position: Int) {
        val item = displayedItem(v, position)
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

    private fun refreshRows(keepScroll: Boolean = true, locatedBookmark: BookmarkSiteItem? = null) {
        val ui = _binding ?: return
        val rows = ui.recyclerView
        val layout = rows.layoutManager ?: return
        val scroll = if (keepScroll && rows.adapter != null) layout.onSaveInstanceState() else null
        val sort = sortType
        val matches = if (searching && !ui.bookmarkSearchInput.text.isNullOrBlank()) {
            BookmarkSearch.find(root, ui.bookmarkSearchInput.text.toString())
        } else null
        searchFolders = matches
        val items = (matches?.keys ?: currentFolder.itemList).toMutableList<BookmarkItem>()
        val paths = mutableMapOf<BookmarkFolderItem, String>()
        adapter = BookmarkAdapter(requireContext(), items, this,
            folderPath = matches?.let { found ->
                { item -> found[item]?.let { folder -> paths.getOrPut(folder) { searchPath(folder) } } }
            },
            locatedBookmark = locatedBookmark,
        )
        if (sort != BookmarkSortType.MANUAL) adapter.sortBookmarks(sort)
        rows.adapter = adapter
        if (scroll != null && items.isNotEmpty()) layout.onRestoreInstanceState(scroll)
        else if (matches != null && items.isNotEmpty()) layout.scrollToPosition(0)
        val empty = items.isEmpty()
        ui.bookmarksEmptyMessage.setText(if (matches == null) R.string.jian_bookmarks_empty else R.string.jian_bookmarks_search_empty)
        ui.bookmarksEmptyAdd.isVisible = matches == null
        ui.emptySymbol.setImageResource(if (matches == null) R.drawable.jian_chrome_bookmark else R.drawable.jian_chrome_search)
        ui.bookmarksEmpty.isVisible = empty
        scheduleViewportUpdate()
    }

    private fun searchPath(folder: BookmarkFolderItem): String =
        folderPath(folder).joinToString(" › ") { it.title }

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
        val bookmarkItem = displayedItem(v, index) ?: return
        val folder = ownerOf(bookmarkItem) ?: return
        inflater.inflate(if (bookmarkItem is BookmarkSiteItem) R.menu.bookmark_site_menu else R.menu.bookmark_folder_menu, menu.menu)
        menu.menu.findItem(R.id.showBookmarkFolder)?.isVisible = searching
        val manualOrder = if (!searching && sortType == BookmarkSortType.MANUAL && reorderTouch?.canReorder() == true) {
            rows.items.toList()
        } else null
        menu.menu.findItem(R.id.bookmarkMoveUp).isVisible = manualOrder != null && index > 0
        menu.menu.findItem(R.id.bookmarkMoveDown).isVisible = manualOrder != null && index < manualOrder.lastIndex

        menu.setOnMenuItemClickListener { item ->
            if (_binding !== ui || ui.recyclerView.adapter !== rows || ownerOf(bookmarkItem) !== folder) {
                return@setOnMenuItemClickListener true
            }
            val offset = when (item.itemId) {
                R.id.bookmarkMoveUp -> -1
                R.id.bookmarkMoveDown -> 1
                else -> 0
            }
            if (offset != 0) {
                if (manualOrder != null) moveBookmarkOnePlace(ui, folder, rows, manualOrder, index, offset)
            } else {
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
            R.id.showBookmarkFolder -> if (searching && item is BookmarkSiteItem) closeSearch(reveal = item)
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
        searchFolders = null
        scrollBeforeSearch = null
        searchStartedHalfExpanded = false
        searchActive = false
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
        val title = if (folder.parent == null) getString(R.string.jian_browser_bookmarks)
            else folder.title?.takeIf { it.isNotBlank() } ?: getString(R.string.jian_bookmark_folder_untitled)
        return BookmarkPath(folder, title)
    }

    private fun folderPath(target: BookmarkFolderItem): List<BookmarkPath> =
        generateSequence(target) { it.parent }.map(::getPath).toList().asReversed()

    private class BookmarkPath(val folder: BookmarkFolderItem, override val title: String) : PathView.Path {
        override fun equals(other: Any?): Boolean {
            return other is BookmarkPath && other.folder == folder
        }

        override fun hashCode(): Int {
            return folder.hashCode()
        }
    }
}
