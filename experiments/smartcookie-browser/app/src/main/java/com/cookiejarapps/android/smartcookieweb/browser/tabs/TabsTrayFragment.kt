package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.content.res.ColorStateList
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.view.forEach
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.BrowserBottomSheet
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentTabstrayBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.ceil
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.tabstray.TabsTray
import mozilla.components.browser.thumbnails.loader.ThumbnailLoader
import mozilla.components.feature.tabs.tabstray.TabsFeature
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper


// A fragment for displaying the tabs tray.

class TabsTrayFragment : BrowserBottomSheet() {
    private val tabsFeature: ViewBoundFeatureWrapper<TabsFeature> = ViewBoundFeatureWrapper()

    lateinit var configuration: Configuration

    private var _binding: FragmentTabstrayBinding? = null
    private val binding get() = _binding!!
    private var listAdapter: TabListAdapter? = null
    private var orderDialog: AlertDialog? = null
    private var tabActionDialog: AlertDialog? = null
    private var revealSelectedTab = false
    private var searchReturnTabId: String? = null
    private var searchStartedHalfExpanded = false

    private val privateGroup get() = configuration.browserTabType == BrowserTabType.PRIVATE

    override val isSheetPrivate: Boolean
        get() = (::configuration.isInitialized && privateGroup) || super.isSheetPrivate

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTabstrayBinding.inflate(inflater, container, false)
        val view = binding.root

        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val browser = requireActivity() as BrowserActivity
        val initialPrivate = savedInstanceState?.getBoolean(PRIVATE_GROUP)
            ?: arguments?.getBoolean(PRIVATE_GROUP) ?: browser.isJianPrivateMode
        configuration = Configuration(if (initialPrivate) BrowserTabType.PRIVATE else BrowserTabType.NORMAL)
        revealSelectedTab = savedInstanceState == null

        val newTabClick = View.OnClickListener {
            val createPrivate = privateGroup
            closeTabsTray()
            browser.openJianTab(privateMode = createPrivate)
        }
        binding.newTab.setOnClickListener(newTabClick)
        binding.tabEmptyCreate.setOnClickListener(newTabClick)
        binding.privateModeSwitch.setOnClickListener {
            showTabGroup(binding.privateModeSwitch.isChecked)
        }

        binding.toolbar.setNavigationIcon(R.drawable.jian_chrome_down)
        binding.toolbar.setNavigationContentDescription(R.string.jian_tabs_dismiss)
        binding.toolbar.setNavigationOnClickListener { closeTabsTray() }
        binding.toolbar.inflateMenu(R.menu.tabstray_menu)
        binding.toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.searchTabs -> if (binding.tabSearchRow.isVisible) closeSearch() else openSearch()
                R.id.sortTabs -> openTabOrder()
                R.id.removeTabs -> {
                    removeTabsDialog()
                }

                R.id.recentlyClosedTabs -> {
                    if (configuration.browserTabType == BrowserTabType.NORMAL) showRecentlyClosed()
                }
            }
            true
        }

        val tabsAdapter = createTabsTray()
        listAdapter = tabsAdapter
        tabsAdapter.onVisibleCountChanged = { count ->
            _binding?.let { current ->
                val message = emptyMessage(current.tabSearchInput.text)
                if (current.tabSearchEmpty.tag != message) {
                    current.tabSearchEmpty.tag = message
                    current.tabSearchEmpty.setText(message)
                }
                current.tabEmptyState.isVisible = count == 0
                updateEmptyCreate(current)
                current.tabsTray.visibility = if (count == 0) View.INVISIBLE else View.VISIBLE
                if (!current.tabSearchRow.isVisible && (revealSelectedTab || searchReturnTabId != null)) {
                    val target = searchReturnTabId
                    searchReturnTabId = null
                    if (count > 0) {
                        val rows = tabsAdapter.currentList
                        val position = rows.indexOfFirst { it.tab.id == target }
                            .takeIf { it >= 0 } ?: rows.indexOfFirst { it.selected }
                        revealSelectedTab = false
                        current.tabsTray.scrollToPosition(position.coerceAtLeast(0))
                    }
                }
            }
        }
        binding.tabSearchInput.doAfterTextChanged {
            binding.tabSearchClear.visibility = if (it.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
            tabsAdapter.search(it?.toString().orEmpty(), getString(R.string.homepage_title))
        }
        binding.tabSearchInput.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                hideSearchKeyboard()
                true
            }
        }
        binding.tabSearchClear.setOnClickListener {
            binding.tabSearchInput.requestFocus()
            binding.tabSearchInput.text?.clear()
        }

        tabsFeature.set(
            feature = TabsFeature(
                tabsTray = tabsAdapter,
                store = components.store,
                defaultTabsFilter = { it.filterFromConfig(configuration) },
                onCloseTray = ::closeTabsTray
            ),
            owner = viewLifecycleOwner,
            view = view
        )

        showTabGroup(privateGroup)
        val owner = viewLifecycleOwner
        val store = components.store
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.flow(owner)
                    .map { state ->
                        Triple(state.selectedTab?.content?.private, state.tabs.size, state.tabs.count { it.content.private })
                    }
                    .distinctUntilChanged()
                    .collect {
                        val secure = isSheetPrivate
                        setSheetPrivate(secure)
                        if (secure) tabActionDialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        updateTabMenuAvailability()
                    }
            }
        }
    }

    private fun showTabGroup(isPrivate: Boolean) {
        val next = Configuration(if (isPrivate) BrowserTabType.PRIVATE else BrowserTabType.NORMAL)
        val changed = configuration != next
        configuration = next
        if (changed) {
            searchReturnTabId = null
            orderDialog?.dismiss()
            tabActionDialog?.dismiss()
            binding.tabsTray.visibility = View.INVISIBLE
            binding.tabEmptyState.isVisible = false
            updateEmptyCreate(binding)
            revealSelectedTab = true
            listAdapter?.setPrivateGroup(isPrivate)
            closeSearch()
        }
        val activeGroup = configuration
        styleGroup(isPrivate)
        tabsFeature.get()?.filterTabs { it.filterFromConfig(activeGroup) }
        binding.toolbar.menu.findItem(R.id.recentlyClosedTabs).isVisible = !isPrivate
        updateTabMenuAvailability()
    }

    private fun styleGroup(isPrivate: Boolean) {
        setSheetPrivate(isSheetPrivate)
        val context = requireContext()
        val ink = context.getColor(tabGroupInk(isPrivate))
        val tint = ColorStateList.valueOf(ink)
        binding.toolbar.apply {
            setTitle(if (isPrivate) R.string.jian_tabs_private else R.string.jian_tabs_normal)
            setTitleTextColor(ink)
            setBackgroundColor(context.getColor(tabGroupFill(isPrivate)))
            navigationIcon = navigationIcon?.mutate()?.apply { setTint(ink) }
            menu.forEach { if (it.icon != null) it.iconTintList = tint }
            overflowIcon = overflowIcon?.mutate()?.apply { setTint(ink) }
        }
        val newTabLabel = context.getString(if (isPrivate) R.string.jian_tabs_new_private_tab else R.string.jian_tabs_new_tab)
        binding.newTab.apply {
            imageTintList = tint
            contentDescription = newTabLabel
            tooltipText = contentDescription
        }
        binding.tabEmptyCreate.apply {
            text = newTabLabel
            setTextColor(ink)
            iconTint = tint
        }
        binding.privateModeSwitch.isChecked = isPrivate
    }

    private fun updateEmptyCreate(ui: FragmentTabstrayBinding) {
        val show = ui.tabEmptyState.isVisible && !ui.tabSearchRow.isVisible
        ui.tabEmptyCreate.isVisible = show
        ui.newTab.visibility = if (show) View.INVISIBLE else View.VISIBLE
    }

    private fun emptyMessage(query: CharSequence?): Int = when {
        !query.isNullOrBlank() -> R.string.jian_tabs_search_empty
        privateGroup -> R.string.jian_tabs_private_empty
        else -> R.string.jian_tabs_empty
    }

    override fun minimumHalfBodyHeight(): Int {
        val ui = binding
        val controls = if (ui.tabSearchRow.isVisible) ui.tabSearchRow else ui.tabControls
        val minimumRowHeight = if (ui.tabsTray.layoutManager is GridLayoutManager) {
            ui.root.resources.getDimensionPixelSize(R.dimen.jian_tab_grid_row_height)
        } else {
            JianChromeStyle.dp(ui.root.context, 64)
        }
        return controls.measuredHeight + halfSheetListHeight(ui.tabsTray, ui.tabEmptyState, minimumRowHeight)
    }

    private fun openSearch() {
        val ui = binding
        val layout = ui.tabsTray.layoutManager as? LinearLayoutManager
        val firstVisible = layout?.findFirstVisibleItemPosition() ?: -1
        searchReturnTabId = listAdapter?.currentList?.getOrNull(firstVisible)?.tab?.id
        revealSelectedTab = false
        searchStartedHalfExpanded = expandSheetForInput()
        ui.tabControls.isVisible = false
        ui.tabSearchRow.isVisible = true
        updateEmptyCreate(ui)
        updateTabMenuAvailability()
        ui.tabSearchInput.requestFocus()
        ui.tabSearchInput.post {
            if (_binding === ui && ui.tabSearchRow.isVisible && ui.tabSearchInput.hasFocus()) {
                ui.root.context.getSystemService(InputMethodManager::class.java)
                    ?.showSoftInput(ui.tabSearchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun hideSearchKeyboard() {
        val input = _binding?.tabSearchInput ?: return
        input.context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    override fun handleSheetBack() = closeSearch()

    private fun closeSearch(restoreSheetSize: Boolean = true): Boolean {
        val ui = _binding ?: return false
        if (!ui.tabSearchRow.isVisible) return false
        hideSearchKeyboard()
        ui.tabSearchInput.clearFocus()
        ui.tabSearchRow.isVisible = false
        ui.tabControls.isVisible = true
        val query = ui.tabSearchInput.text
        if (query.isNullOrEmpty()) {
            listAdapter?.search("", getString(R.string.homepage_title))
        } else query.clear()
        updateTabMenuAvailability()
        if (restoreSheetSize && searchStartedHalfExpanded) restoreHalfSheetAfterInput()
        searchStartedHalfExpanded = false
        return true
    }

    private fun updateTabMenuAvailability() {
        val ui = _binding ?: return
        val groupSize = components.store.state.tabs.count { it.filterFromConfig(configuration) }
        val searching = ui.tabSearchRow.isVisible
        val search = ui.toolbar.menu.findItem(R.id.searchTabs)
        val title = getString(if (searching) R.string.jian_tabs_search_close else R.string.jian_tabs_search)
        if (search.title != title) {
            search.title = title
            search.setIcon(if (searching) R.drawable.mozac_ic_cross_24 else R.drawable.mozac_ic_search_24)
        }
        ui.toolbar.menu.findItem(R.id.sortTabs).isEnabled = !searching && groupSize > 1
        ui.toolbar.menu.findItem(R.id.removeTabs).isEnabled = groupSize > 0
    }

    private fun openTabOrder() {
        val ui = _binding ?: return
        if (ui.tabSearchRow.isVisible || orderDialog?.isShowing == true) return
        val group = configuration
        val app = components
        val tabs = app.store.state.tabs.filter { it.filterFromConfig(group) }
        if (tabs.size < 2) return
        val privateGroup = group.browserTabType == BrowserTabType.PRIVATE
        val context = requireContext().applicationContext
        orderDialog = showTabOrderDialog(requireContext(), tabs) { order ->
            if (_binding !== ui || configuration != group || !order.applyTo(app.store, privateGroup)) {
                Toast.makeText(context, R.string.jian_tabs_sort_changed, Toast.LENGTH_SHORT).show()
            } else if (!privateGroup) {
                app.checkpointSessions {
                    if (_binding === ui) Toast.makeText(context, R.string.jian_tabs_sort_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun removeTabsDialog() {
        if (tabActionDialog?.isShowing == true) return
        val activeGroup = configuration
        val state = components.store.state
        val tabs = state.tabs.filter { it.filterFromConfig(activeGroup) }
        if (tabs.isEmpty()) return
        val ids = tabs.map { it.id }
        val selected = tabs.firstOrNull { it.id == state.selectedTabId }
        val commands = buildList<Pair<Int, () -> Unit>> {
            if (selected != null) {
                add(R.string.close_current_tab to {
                    if (configuration == activeGroup && components.store.state.selectedTabId == selected.id) {
                        closeTabs(listOf(selected.id))
                    } else {
                        showCloseTargetsChanged()
                    }
                })
                if (tabs.size > 1) add(R.string.jian_tabs_close_others to {
                    confirmCloseTabs(activeGroup, ids.filterNot { it == selected.id }, selected.id)
                })
            }
            if (tabs.size > 1 || selected == null) {
                add(R.string.jian_tabs_close_group to { confirmCloseTabs(activeGroup, ids) })
            }
        }
        showTabActionDialog(MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.jian_tabs_close)
            .setItems(commands.map { getText(it.first) }.toTypedArray()) { _, index ->
                commands[index].second()
            }
            .setNegativeButton(android.R.string.cancel, null))
    }

    private fun confirmCloseTabs(group: Configuration, ids: List<String>, keepId: String? = null) {
        val isPrivate = group.browserTabType == BrowserTabType.PRIVATE
        val groupName = getString(if (isPrivate) R.string.jian_tabs_private else R.string.jian_tabs_normal)
        val count = getString(R.string.jian_tabs_close_count, ids.size, groupName)
        val message = if (isPrivate) "$count\n${getString(R.string.jian_tabs_close_private_warning)}" else count
        val targets = ids.toSet()
        showTabActionDialog(MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (keepId == null) R.string.jian_tabs_close_group else R.string.jian_tabs_close_others)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_tabs_close) { _, _ ->
                val state = components.store.state
                val currentTargets = state.tabs.asSequence().filter { it.filterFromConfig(group) && it.id != keepId }
                    .map { it.id }.toSet()
                if (configuration == group && (keepId == null || state.selectedTabId == keepId) && currentTargets == targets) {
                    closeTabs(ids)
                } else {
                    showCloseTargetsChanged()
                }
            })
    }

    private fun showTabActionDialog(builder: MaterialAlertDialogBuilder): AlertDialog {
        tabActionDialog?.dismiss()
        val dialog = builder.create()
        if (isSheetPrivate) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        tabActionDialog = dialog
        dialog.setOnDismissListener { if (tabActionDialog === dialog) tabActionDialog = null }
        dialog.show()
        return dialog
    }

    private fun showCloseTargetsChanged() {
        Toast.makeText(requireContext(), R.string.jian_tabs_close_targets_changed, Toast.LENGTH_SHORT).show()
    }

    private fun closeTabs(ids: List<String>) {
        val state = components.store.state
        val idSet = ids.toSet()
        val closing = state.tabs.filter { it.id in idSet }
        if (closing.isEmpty()) return
        val selected = state.selectedTab
        components.recentlyClosed.remember(closing)
        var nextId: String? = null
        if (selected != null && selected.id in idSet) {
            val remaining = state.tabs.filterNot { it.id in idSet }
            val fallback = remaining.lastOrNull { it.content.private == selected.content.private }
                ?: remaining.lastOrNull { !it.content.private }
            nextId = fallback?.id ?: components.tabsUseCases.addTab(
                "about:homepage", selectTab = false, startLoading = false,
            )
            (requireActivity() as BrowserActivity).showJianTab(nextId)
        }
        components.tabsUseCases.removeTabs(closing.map { it.id })
    }

    private fun showRecentlyClosed() {
        if (privateGroup || tabActionDialog?.isShowing == true) return
        val browser = requireActivity() as BrowserActivity
        val recentlyClosed = components.recentlyClosed
        val history = recentlyClosed.snapshot()
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.jian_tabs_recent)
            .setNegativeButton(android.R.string.cancel, null)
        if (history.isEmpty()) {
            showTabActionDialog(builder.setMessage(R.string.jian_tabs_recent_empty))
            return
        }

        val status = TextView(builder.context).apply {
            val horizontal = JianChromeStyle.dp(context, 24)
            val vertical = JianChromeStyle.dp(context, 8)
            setPadding(horizontal, vertical, horizontal, vertical)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            isVisible = false
        }
        val dialog = showTabActionDialog(builder.setView(status)
            .setItems(history.map { it.state.title.ifBlank { it.state.url } }.toTypedArray(), null))
        val list = dialog.listView
        val cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        var restoring = false
        fun setRestoring(value: Boolean) {
            restoring = value
            list.isEnabled = !value
            cancel.isEnabled = !value
            dialog.setCancelable(!value)
        }
        list.setOnItemClickListener { _, _, index, _ ->
            if (restoring || privateGroup || tabActionDialog !== dialog) return@setOnItemClickListener
            val tab = history.getOrNull(index) ?: return@setOnItemClickListener
            status.isVisible = true
            if (!recentlyClosed.contains(tab)) {
                status.setText(R.string.jian_tabs_recent_changed)
                return@setOnItemClickListener
            }
            status.setText(R.string.jian_tabs_recent_restoring)
            setRestoring(true)
            browser.restoreJianTab(tab) { opened ->
                if (tabActionDialog === dialog && dialog.isShowing) {
                    if (opened) {
                        dialog.dismiss()
                        closeTabsTray()
                    } else {
                        setRestoring(false)
                        status.setText(if (recentlyClosed.contains(tab)) R.string.jian_tabs_recent_restore_failed
                            else R.string.jian_tabs_recent_changed)
                    }
                }
            }
        }
    }

    private fun closeTabsTray() {
        closeSearch(restoreSheetSize = false)
        dismiss()
    }

    private fun canActOnTab(shown: TabSessionState): Boolean {
        val ui = _binding ?: return false
        val adapter = listAdapter ?: return false
        val live = components.store.state.findTab(shown.id)
        if (live != null && adapter.matchesCurrentFilter(shown) && adapter.matchesCurrentFilter(live)) return true
        Toast.makeText(ui.root.context, R.string.jian_tabs_close_targets_changed, Toast.LENGTH_SHORT).show()
        return false
    }

    private fun createTabsTray(): TabListAdapter {
        val thumbnailLoader = ThumbnailLoader(components.thumbnailStorage)

        val adapter = TabListAdapter(
            thumbnailLoader = thumbnailLoader,
            delegate = object : TabsTray.Delegate {
                override fun onTabSelected(tab: TabSessionState, source: String?) {
                    if (!canActOnTab(tab)) return
                    val browser = requireActivity() as BrowserActivity
                    closeTabsTray()
                    browser.showJianTab(tab.id)
                }

                override fun onTabClosed(tab: TabSessionState, source: String?) {
                    if (!canActOnTab(tab)) return
                    closeTabs(listOf(tab.id))
                }
            }
        )
        adapter.setPrivateGroup(configuration.browserTabType == BrowserTabType.PRIVATE)

        binding.tabsTray.adapter = adapter
        val preferences = UserPreferences(requireContext())
        binding.tabsTray.layoutManager = if (preferences.showTabsInGrid) {
            GridLayoutManager(context, 1).apply {
                reverseLayout = preferences.stackFromBottom
                binding.tabsTray.addOnLayoutChangeListener { list, _, _, _, _, _, _, _, _ ->
                    val available = list.width - list.paddingLeft - list.paddingRight
                    val titleSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, list.resources.displayMetrics)
                    val minimumCardWidth = JianChromeStyle.dp(list.context, 78) + ceil(titleSize * 5).toInt()
                    val columns = if (available / 2 >= minimumCardWidth) 2 else 1
                    if (spanCount != columns) {
                        val anchor = findFirstVisibleItemPosition()
                        spanCount = columns
                        if (anchor >= 0 && !revealSelectedTab) scrollToPosition(anchor)
                    }
                }
            }
        } else {
            LinearLayoutManager(context).apply { stackFromEnd = preferences.stackFromBottom }
        }

        return adapter
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::configuration.isInitialized) outState.putBoolean(PRIVATE_GROUP, privateGroup)
    }

    override fun onDestroyView() {
        orderDialog?.dismiss()
        orderDialog = null
        tabActionDialog?.dismiss()
        tabActionDialog = null
        listAdapter?.onVisibleCountChanged = {}
        listAdapter = null
        searchReturnTabId = null
        searchStartedHalfExpanded = false
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val PRIVATE_GROUP = "private_group"

        internal fun create(privateGroup: Boolean) = TabsTrayFragment().apply {
            arguments = Bundle().apply { putBoolean(PRIVATE_GROUP, privateGroup) }
        }
    }
}

enum class BrowserTabType { NORMAL, PRIVATE }

data class Configuration(val browserTabType: BrowserTabType)

fun TabSessionState.filterFromConfig(configuration: Configuration): Boolean {
    val isPrivate = configuration.browserTabType == BrowserTabType.PRIVATE

    return content.private == isPrivate
}
