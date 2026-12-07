package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.view.forEach
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BuildConfig
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.BrowserBottomSheet
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentTabstrayBinding
import com.cookiejarapps.android.smartcookieweb.databinding.JianRecentlyClosedItemBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.ceil
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.recover.RecoverableTab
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
    private var tabActionsPopup: PopupMenu? = null
    private var revealSelectedTab = false
    private var searchReturnTabId: String? = null
    private var resetSearchScroll = false
    private var searchStartedHalfExpanded = false
    private var closeFeedbackJob: Job? = null
    private var undoTab: RecoverableTab? = null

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

        fun createTab() {
            val createPrivate = privateGroup
            closeTabsTray()
            browser.openJianTab(privateMode = createPrivate)
        }
        binding.tabEmptyCreate.setOnClickListener { createTab() }
        binding.tabCloseUndo.setOnClickListener { undoClose() }

        binding.toolbar.inflateMenu(R.menu.tabstray_menu)
        adaptSearchEntry(binding)
        (binding.toolbar.menu.findItem(R.id.privateModeSwitch).actionView as? MaterialSwitch)?.let { switch ->
            switch.setOnClickListener { showTabGroup(switch.isChecked) }
        }
        binding.toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.newTab -> createTab()
                R.id.dismissTabs -> closeTabsTray()
                R.id.searchTabs -> openSearch()
                R.id.changeTabLayout -> toggleTabLayout()
                R.id.sortTabs -> openTabOrder()
                R.id.keepAliveTabs -> openTabKeepAlive()
                R.id.selectTabsToClose -> selectTabsToClose()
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
                if (current.tabSearchRow.isVisible) {
                    if (resetSearchScroll) {
                        resetSearchScroll = false
                        if (count > 0) {
                            current.tabsTray.stopScroll()
                            (current.tabsTray.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
                        }
                    }
                } else if (revealSelectedTab || searchReturnTabId != null) {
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
            resetSearchScroll = binding.tabSearchRow.isVisible
            tabsAdapter.search(it?.toString().orEmpty(), getString(R.string.homepage_title))
        }
        binding.tabSearchInput.setOnEditorActionListener { _, action, event ->
            if (event == null) {
                if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            } else {
                if ((event.keyCode != KeyEvent.KEYCODE_ENTER && event.keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER) ||
                    !event.hasNoModifiers()) return@setOnEditorActionListener false
                if (event.action != KeyEvent.ACTION_UP || event.isCanceled) return@setOnEditorActionListener true
            }
            val ui = _binding ?: return@setOnEditorActionListener false
            if (!ui.tabSearchRow.isVisible) return@setOnEditorActionListener false
            if (BaseInputConnection.getComposingSpanStart(ui.tabSearchInput.editableText) < 0) {
                val result = tabsAdapter.confirmedSingleSearchResult(components.store.state.tabs)
                if (result != null && openTabFromTray(result)) return@setOnEditorActionListener true
            }
            hideSearchKeyboard()
            true
        }
        binding.tabSearchClear.setOnClickListener {
            binding.tabSearchInput.requestFocus()
            binding.tabSearchInput.text?.clear()
        }
        binding.tabSearchClose.setOnClickListener { closeSearch() }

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
        val suspendedTabs = components.tabSleepStatus.ids
        tabsAdapter.setSuspendedTabs(suspendedTabs.value)
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) { suspendedTabs.collect(tabsAdapter::setSuspendedTabs) }
        }
        if (BuildConfig.JIAN_ECOSYSTEM) {
            val taskTab = components.ecosystemPageRead.taskTab
            tabsAdapter.setTaskTab(taskTab.value)
            owner.lifecycleScope.launch {
                owner.repeatOnLifecycle(Lifecycle.State.STARTED) { taskTab.collect(tabsAdapter::setTaskTab) }
            }
        }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val preferences = UserPreferences(view.context)
                val keepAlive = components.tabKeepAlive
                store.flow(owner)
                    .map { state ->
                        val groupState = Triple(state.selectedTab?.content?.private, state.tabs.size, state.tabs.count { it.content.private })
                        groupState to (state.restoreComplete && preferences.backgroundTabSleep && keepAlive.hasChoices(state.tabs))
                    }
                    .distinctUntilChanged()
                    .collect {
                        val secure = isSheetPrivate
                        setSheetPrivate(secure)
                        if (secure) {
                            clearCloseFeedback()
                            tabActionDialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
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
            clearCloseFeedback()
            searchReturnTabId = null
            orderDialog?.dismiss()
            tabActionDialog?.dismiss()
            tabActionsPopup?.dismiss()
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
        binding.toolbarAppbar.setBackgroundColor(context.getColor(tabGroupFill(isPrivate)))
        binding.tabSearchClose.imageTintList = tint
        binding.tabSearchInput.hint = getText(if (isPrivate) R.string.jian_tabs_private_search_hint else R.string.jian_tabs_search_hint)
        binding.toolbar.apply {
            title = if (isPrivate) context.getText(R.string.jian_tabs_header_private) else null
            setTitleTextColor(ink)
            menu.forEach { if (it.icon != null) it.iconTintList = tint }
            overflowIcon = overflowIcon?.mutate()?.apply { setTint(ink) }
        }
        val newTabLabel = context.getString(if (isPrivate) R.string.jian_tabs_new_private_tab else R.string.jian_tabs_new_tab)
        binding.toolbar.menu.findItem(R.id.newTab).apply {
            title = newTabLabel
            contentDescription = newTabLabel
            tooltipText = newTabLabel
        }
        binding.tabEmptyCreate.apply {
            text = newTabLabel
            setTextColor(ink)
            iconTint = tint
        }
        (binding.toolbar.menu.findItem(R.id.privateModeSwitch).actionView as? MaterialSwitch)?.isChecked = isPrivate
    }

    private fun updateEmptyCreate(ui: FragmentTabstrayBinding) {
        val show = ui.tabEmptyState.isVisible && !ui.tabSearchRow.isVisible
        ui.tabEmptyCreate.isVisible = show
        ui.toolbar.menu.findItem(R.id.newTab).isVisible = !show && !ui.tabSearchRow.isVisible
    }

    private fun emptyMessage(query: CharSequence?): Int = when {
        !query.isNullOrBlank() -> R.string.jian_tabs_search_empty
        privateGroup -> R.string.jian_tabs_private_empty
        else -> R.string.jian_tabs_empty
    }

    private fun adaptSearchEntry(ui: FragmentTabstrayBinding) {
        val searchItem = ui.toolbar.menu.findItem(R.id.searchTabs)
        val minimumRowWidth = JianChromeStyle.dp(ui.root.context, MIN_ROW_WIDTH_FOR_SEARCH_ICON_DP)
        var searchInToolbar = true
        ui.toolbarAppbar.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val width = right - left
            val fitsInToolbar = width >= minimumRowWidth
            if (width > 0 && searchInToolbar != fitsInToolbar) {
                searchInToolbar = fitsInToolbar
                ui.toolbar.dismissPopupMenus()
                searchItem.setShowAsAction(if (fitsInToolbar) MenuItem.SHOW_AS_ACTION_ALWAYS else MenuItem.SHOW_AS_ACTION_NEVER)
            }
        }
    }

    override fun minimumHalfBodyHeight(): Int {
        val ui = binding
        val minimumRowHeight = if (ui.tabsTray.layoutManager is GridLayoutManager) {
            ui.root.resources.getDimensionPixelSize(R.dimen.jian_tab_grid_row_height)
        } else {
            JianChromeStyle.dp(ui.root.context, 64)
        }
        val feedbackHeight = if (ui.tabCloseFeedback.isVisible) ui.tabCloseFeedback.measuredHeight else 0
        return feedbackHeight + halfSheetListHeight(ui.tabsTray, ui.tabEmptyState, minimumRowHeight)
    }

    private fun openSearch() {
        val ui = binding
        if (ui.tabSearchRow.isVisible) return
        val layout = ui.tabsTray.layoutManager as? LinearLayoutManager
        val firstVisible = layout?.findFirstVisibleItemPosition() ?: -1
        searchReturnTabId = listAdapter?.currentList?.getOrNull(firstVisible)?.tab?.id
        revealSelectedTab = false
        searchStartedHalfExpanded = expandSheetForInput()
        ui.tabActionRow.isVisible = false
        ui.tabSearchRow.isVisible = true
        updateEmptyCreate(ui)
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
        ui.tabActionRow.isVisible = true
        resetSearchScroll = false
        if (restoreSheetSize && searchReturnTabId == null) revealSelectedTab = true
        val query = ui.tabSearchInput.text
        if (query.isNullOrEmpty()) {
            listAdapter?.search("", getString(R.string.homepage_title))
        } else query.clear()
        updateEmptyCreate(ui)
        updateTabMenuAvailability()
        if (restoreSheetSize) {
            if (searchStartedHalfExpanded) restoreHalfSheetAfterInput()
            ui.toolbar.post {
                if (_binding === ui && ui.tabActionRow.isVisible && !ui.toolbar.isInTouchMode) {
                    if (ui.toolbar.findViewById<View>(R.id.searchTabs)?.requestFocus() != true) {
                        ui.tabActionRow.findViewById<View>(R.id.jian_sheet_resize)?.requestFocus()
                    }
                }
            }
        }
        searchStartedHalfExpanded = false
        return true
    }

    private fun updateTabMenuAvailability() {
        val ui = _binding ?: return
        val state = components.store.state
        val tabs = state.tabs
        val groupSize = tabs.count { it.filterFromConfig(configuration) }
        ui.toolbar.menu.findItem(R.id.sortTabs).isEnabled = groupSize > 1
        ui.toolbar.menu.findItem(R.id.removeTabs).isEnabled = groupSize > 0
        ui.toolbar.menu.findItem(R.id.selectTabsToClose).isEnabled = groupSize > 1
        ui.toolbar.menu.findItem(R.id.keepAliveTabs).apply {
            isVisible = !privateGroup && UserPreferences(ui.root.context).backgroundTabSleep
            isEnabled = isVisible && state.restoreComplete && components.tabKeepAlive.hasChoices(tabs)
        }
    }

    private fun openTabKeepAlive() {
        val ui = _binding ?: return
        val context = ui.root.context
        val preferences = UserPreferences(context)
        if (privateGroup || !preferences.backgroundTabSleep || tabActionDialog?.isShowing == true) return

        val app = components
        val keepAlive = app.tabKeepAlive
        val state = app.store.state
        if (!state.restoreComplete) return
        val tabs = keepAlive.choices(state.tabs)
        if (tabs.isEmpty()) return
        val sites = tabSiteLabels(tabs)
        val labels = tabs.map { tab ->
            val title = tab.content.title.ifBlank { tab.content.url }
            sites[tab.id]?.let { site -> getString(R.string.jian_site_named_state, title, site) } ?: title
        }.toTypedArray()
        val selection = tabs.mapNotNullTo(mutableSetOf()) { tab -> tab.id.takeIf(keepAlive.ids::contains) }
        showTabActionDialog(MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_tabs_keep_alive)
            .setMultiChoiceItems(labels, BooleanArray(tabs.size) { tabs[it].id in selection }) { _, index, checked ->
                val id = tabs[index].id
                if (checked) selection.add(id) else selection.remove(id)
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.mozac_feature_prompts_ok) { _, _ ->
                if (_binding === ui && !privateGroup && preferences.backgroundTabSleep) {
                    val previous = keepAlive.ids
                    if (keepAlive.replace(app.store, selection)) {
                        (previous - keepAlive.ids).forEach { listAdapter?.refreshTabActions(it) }
                        checkpointTabKeepAlive(ui)
                    }
                    updateTabMenuAvailability()
                }
            })
    }

    private fun canShowTabKeepAlive(tab: TabSessionState): Boolean {
        val ui = _binding ?: return false
        return !privateGroup && UserPreferences(ui.root.context).backgroundTabSleep &&
            components.tabKeepAlive.canChoose(tab)
    }

    private fun canShowTabActions(tab: TabSessionState): Boolean =
        tab.canDuplicateTab(activeTaskTabId()) || canShowTabKeepAlive(tab)

    private fun openTabActions(anchor: View, shown: TabSessionState): Boolean {
        val ui = _binding ?: return false
        val app = components
        val state = app.store.state
        if (!anchor.isAttachedToWindow || !state.restoreComplete || tabActionDialog?.isShowing == true) return false
        if (!canActOnTab(shown)) return false
        val live = state.findTab(shown.id) ?: return false
        val canDuplicate = live.canDuplicateTab(activeTaskTabId())
        val canKeepAlive = canShowTabKeepAlive(live)
        if (!canDuplicate && !canKeepAlive) return false

        val enable = live.id !in app.tabKeepAlive.ids
        val keepAliveAction = if (enable) R.string.jian_tab_keep_alive_enable else R.string.jian_tab_keep_alive_disable
        tabActionsPopup?.dismiss()
        val popup = PopupMenu(ui.root.context, anchor, Gravity.END)
        if (canDuplicate) popup.menu.add(Menu.NONE, R.string.jian_tab_duplicate, Menu.NONE, R.string.jian_tab_duplicate)
        if (canKeepAlive) popup.menu.add(Menu.NONE, keepAliveAction, Menu.NONE, keepAliveAction)
        popup.setOnMenuItemClickListener { item ->
            if (_binding !== ui || !canActOnTab(shown)) return@setOnMenuItemClickListener true
            val current = app.store.state.findTab(live.id) ?: return@setOnMenuItemClickListener true
            when (item.itemId) {
                R.string.jian_tab_duplicate -> duplicateTab(ui, live, current)
                keepAliveAction -> if (canShowTabKeepAlive(current) && app.tabKeepAlive.setProtected(app.store, current.id, enable)) {
                    listAdapter?.refreshTabActions(current.id)
                    updateTabMenuAvailability()
                    checkpointTabKeepAlive(ui)
                    val feedback = if (enable) R.string.jian_tab_keep_alive_enabled else R.string.jian_tab_keep_alive_disabled
                    Toast.makeText(ui.root.context, feedback, Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        popup.setOnDismissListener { if (tabActionsPopup === popup) tabActionsPopup = null }
        tabActionsPopup = popup
        popup.show()
        return true
    }

    private fun duplicateTab(ui: FragmentTabstrayBinding, shown: TabSessionState, current: TabSessionState) {
        if (!current.matchesDuplicateSource(shown) || !current.canDuplicateTab(activeTaskTabId())) {
            Toast.makeText(ui.root.context, R.string.jian_tabs_close_targets_changed, Toast.LENGTH_SHORT).show()
            return
        }
        val group = configuration
        val browser = requireActivity() as BrowserActivity
        fun stillRequested(): Boolean = _binding === ui && configuration == group && dialog?.isShowing == true &&
            listAdapter?.matchesCurrentFilter(current) == true
        browser.duplicateJianTab(current, ::stillRequested) { opened ->
            if (!stillRequested()) return@duplicateJianTab
            if (opened) closeTabsTray()
            else Toast.makeText(ui.root.context, R.string.jian_tab_duplicate_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkpointTabKeepAlive(ui: FragmentTabstrayBinding) {
        components.checkpointSessions {
            if (_binding === ui) {
                Toast.makeText(ui.root.context, R.string.jian_tabs_keep_alive_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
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
        val app = components
        val state = app.store.state
        val tabs = state.tabs.filter { it.filterFromConfig(activeGroup) }
        if (tabs.isEmpty()) return
        val task = activeTaskTabId()
        val keepOpen = app.tabKeepAlive.ids
        val selection = TabCloseSelection(tabs, privateGroup, task, keepOpen)
        fun retainedCount(keepId: String? = null) = tabs.count { it.id != keepId && (it.id == task || it.id in keepOpen) }
        val selected = tabs.firstOrNull { it.id == state.selectedTabId }
        val commands = buildList<Pair<Int, () -> Unit>> {
            if (selected != null) {
                add(R.string.close_current_tab to {
                    if (configuration == activeGroup && components.store.state.selectedTabId == selected.id) {
                        closeTabs(listOf(selected.id), offerUndo = true)
                    } else {
                        showCloseTargetsChanged()
                    }
                })
                if (selection.bulkIds(selected.id).isNotEmpty()) add(R.string.jian_tabs_close_others to {
                    confirmCloseTabs(activeGroup, selection, retainedCount(selected.id), selected.id)
                })
            }
            if ((tabs.size > 1 || selected == null) && selection.candidates.isNotEmpty()) {
                add(R.string.jian_tabs_close_group to { confirmCloseTabs(activeGroup, selection, retainedCount()) })
            }
        }
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.jian_tabs_close)
            .setNegativeButton(android.R.string.cancel, null)
        if (commands.isEmpty()) builder.setMessage(R.string.jian_tabs_close_none)
        else builder.setItems(commands.map { getText(it.first) }.toTypedArray()) { _, index -> commands[index].second() }
        showTabActionDialog(builder)
    }

    private fun activeTaskTabId(): String? =
        if (BuildConfig.JIAN_ECOSYSTEM) components.ecosystemPageRead.taskTab.value else null

    private fun selectTabsToClose() {
        val ui = _binding ?: return
        if (tabActionDialog?.isShowing == true) return
        val group = configuration
        val app = components
        val selection = TabCloseSelection(app.store.state.tabs, privateGroup, activeTaskTabId())
        if (selection.candidates.isEmpty()) return
        val sites = tabSiteLabels(selection.candidates)
        val keepAliveAtSelection = app.tabKeepAlive.ids
        val labels = selection.candidates.map { tab ->
            val title = if (tab.content.url == "about:homepage") getString(R.string.homepage_title)
            else tab.content.title.ifBlank { tab.content.url }
            val named = sites[tab.id]?.let { getString(R.string.jian_tabs_title_with_site, title, it) } ?: title
            if (tab.id in keepAliveAtSelection) getString(R.string.jian_tabs_marked_keep_alive, named) else named
        }.toTypedArray()
        val selectedIds = mutableSetOf<String>()
        val dialog = showTabActionDialog(MaterialAlertDialogBuilder(ui.root.context)
            .setTitle(R.string.jian_tabs_select_to_close)
            .setMultiChoiceItems(labels, BooleanArray(labels.size)) { picker, index, checked ->
                val tabId = selection.candidates[index].id
                if (checked) selectedIds.add(tabId) else selectedIds.remove(tabId)
                (picker as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = selectedIds.isNotEmpty()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_tabs_review_close, null))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            isEnabled = false
            setOnClickListener {
                val liveTabs = app.store.state.tabs
                val ids = selection.resolve(selectedIds, liveTabs, activeTaskTabId())
                if (_binding !== ui || configuration != group || ids == null) {
                    dialog.dismiss()
                    if (_binding === ui) showCloseTargetsChanged()
                    return@setOnClickListener
                }
                val marked = ids.filter(app.tabKeepAlive.ids::contains)
                val notice = if (marked.isNotEmpty()) getString(R.string.jian_tabs_close_marked_count, marked.size) else null
                showCloseConfirmation(group, R.string.jian_tabs_close_selected, ids.size, notice) {
                    val confirmed = selection.resolve(selectedIds, app.store.state.tabs, activeTaskTabId())
                    if (_binding === ui && configuration == group && confirmed == ids &&
                        ids.filter(app.tabKeepAlive.ids::contains) == marked
                    ) {
                        closeTabs(ids, offerUndo = ids.size == 1)
                    } else if (_binding === ui) {
                        showCloseTargetsChanged()
                    }
                }
            }
        }
    }

    private fun confirmCloseTabs(group: Configuration, selection: TabCloseSelection, retainedCount: Int, keepId: String? = null) {
        val targets = selection.bulkIds(keepId)
        val notice = if (retainedCount > 0) getString(R.string.jian_tabs_close_retained_count, retainedCount) else null
        val title = if (keepId == null) R.string.jian_tabs_close_group else R.string.jian_tabs_close_others
        showCloseConfirmation(group, title, targets.size, notice) {
            val app = components
            val state = app.store.state
            val ids = selection.resolveBulk(state.tabs, activeTaskTabId(), app.tabKeepAlive.ids, keepId)
            if (configuration == group && (keepId == null || state.selectedTabId == keepId) && ids != null) {
                closeTabs(ids)
            } else {
                showCloseTargetsChanged()
            }
        }
    }

    private fun showCloseConfirmation(group: Configuration, title: Int, size: Int, notice: String?, close: () -> Unit) {
        val isPrivate = group.browserTabType == BrowserTabType.PRIVATE
        val groupName = getString(if (isPrivate) R.string.jian_tabs_private else R.string.jian_tabs_normal)
        val count = getString(R.string.jian_tabs_close_count, size, groupName)
        val message = listOfNotNull(count, notice, getString(R.string.jian_tabs_close_private_warning).takeIf { isPrivate })
            .joinToString("\n")
        showTabActionDialog(MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_tabs_close) { _, _ -> close() })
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

    private fun closeTabs(ids: List<String>, offerUndo: Boolean = false) {
        val state = components.store.state
        val idSet = ids.toSet()
        val closing = state.tabs.filter { it.id in idSet }
        if (closing.isEmpty()) return
        clearCloseFeedback()
        val selected = state.selectedTab
        val app = components
        val task = activeTaskTabId()
        val saved = app.recentlyClosed.remember(closing, task)
        val undo = saved.singleOrNull()?.takeIf { offerUndo && closing.size == 1 && !isSheetPrivate }
        if (selected != null && selected.id in idSet) {
            val nextId = tabAfterClosingSelection(state.tabs, selected, idSet + listOfNotNull(task)) ?: app.tabsUseCases.addTab(
                "about:homepage", selectTab = false, startLoading = false,
            )
            (requireActivity() as BrowserActivity).showJianTab(nextId)
        }
        app.tabsUseCases.removeTabs(closing.map { it.id })
        if (undo != null) {
            closeFeedbackJob = viewLifecycleOwner.lifecycleScope.launch {
                val store = app.store
                val removed = withTimeoutOrNull(5_000) { store.flow().first { it.findTab(undo.state.id) == null } }
                if (removed != null && !isSheetPrivate && app.recentlyClosed.contains(undo)) {
                    undoTab = undo
                    showCloseFeedback(R.string.jian_tabs_closed, canUndo = true)
                    expireCloseFeedback()
                }
            }
        }
    }

    private fun showCloseFeedback(message: Int, canUndo: Boolean) {
        val ui = _binding ?: return
        ui.tabCloseStatus.setText(message)
        ui.tabCloseUndo.isEnabled = canUndo
        ui.tabCloseFeedback.isVisible = true
        scheduleViewportUpdate()
    }

    private suspend fun expireCloseFeedback() {
        val accessibility = requireContext().getSystemService(AccessibilityManager::class.java)
        val duration = if (Build.VERSION.SDK_INT >= 29 && accessibility != null) {
            accessibility.getRecommendedTimeoutMillis(5_000, AccessibilityManager.FLAG_CONTENT_TEXT or
                AccessibilityManager.FLAG_CONTENT_CONTROLS)
        } else if (accessibility?.isTouchExplorationEnabled == true) 15_000 else 5_000
        delay(duration.toLong())
        clearCloseFeedback()
    }

    private fun clearCloseFeedback() {
        closeFeedbackJob?.cancel()
        closeFeedbackJob = null
        undoTab = null
        val feedback = _binding?.tabCloseFeedback ?: return
        if (feedback.isVisible) {
            feedback.isVisible = false
            scheduleViewportUpdate()
        }
    }

    private fun undoClose() {
        val ui = _binding ?: return
        val tab = undoTab ?: return
        if (isSheetPrivate || !ui.tabCloseUndo.isEnabled) return
        closeFeedbackJob?.cancel()
        showCloseFeedback(R.string.jian_tabs_recent_restoring, canUndo = false)
        val browser = requireActivity() as BrowserActivity
        browser.restoreJianTab(tab) { opened ->
            if (_binding !== ui || undoTab !== tab || isSheetPrivate) return@restoreJianTab
            if (opened) {
                closeTabsTray()
            } else {
                val canRetry = components.recentlyClosed.contains(tab)
                val message = if (canRetry) R.string.jian_tabs_recent_restore_failed else R.string.jian_tabs_recent_changed
                showCloseFeedback(message, canUndo = canRetry)
                closeFeedbackJob = viewLifecycleOwner.lifecycleScope.launch { expireCloseFeedback() }
            }
        }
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
        val sites = recentlyClosedSiteLabels(history)
        val entries = object : ArrayAdapter<RecoverableTab>(builder.context, 0, history) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = if (convertView == null) {
                    JianRecentlyClosedItemBinding.inflate(LayoutInflater.from(context), parent, false)
                } else {
                    JianRecentlyClosedItemBinding.bind(convertView)
                }
                val entry = requireNotNull(getItem(position)).state
                val title = entry.title.ifBlank { entry.url }
                val site = sites[entry.id]
                row.recentTitle.text = title
                row.recentTitle.maxLines = if (site == null) 2 else 1
                row.recentTitle.contentDescription = site?.let { context.getString(R.string.jian_tabs_title_with_site, title, it) }
                row.recentSite.text = site
                row.recentSite.isVisible = site != null
                return row.root
            }
        }
        val dialog = showTabActionDialog(builder.setView(status).setAdapter(entries, null))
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
        clearCloseFeedback()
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

    private fun openTabFromTray(tab: TabSessionState): Boolean {
        if (!canActOnTab(tab)) return false
        val browser = requireActivity() as BrowserActivity
        closeTabsTray()
        browser.showJianTab(tab.id)
        return true
    }

    private fun createTabsTray(): TabListAdapter {
        val thumbnailLoader = ThumbnailLoader(components.thumbnailStorage)
        val preferences = UserPreferences(requireContext())

        val adapter = TabListAdapter(
            thumbnailLoader = thumbnailLoader,
            showGrid = preferences.showTabsInGrid,
            delegate = object : TabsTray.Delegate {
                override fun onTabSelected(tab: TabSessionState, source: String?) {
                    openTabFromTray(tab)
                }

                override fun onTabClosed(tab: TabSessionState, source: String?) {
                    if (!canActOnTab(tab)) return
                    closeTabs(listOf(tab.id), offerUndo = true)
                }
            },
            canOpenTabActions = ::canShowTabActions,
            onOpenTabActions = ::openTabActions,
        )
        adapter.setPrivateGroup(configuration.browserTabType == BrowserTabType.PRIVATE)

        val tray = binding.tabsTray
        tray.adapter = adapter
        applyTabLayout(tray, adapter.showsGrid, preferences.stackFromBottom)
        tray.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val grid = tray.layoutManager as? GridLayoutManager ?: return@addOnLayoutChangeListener
            val columns = tabGridColumns(tray)
            if (grid.spanCount != columns) {
                val anchor = grid.findFirstVisibleItemPosition()
                grid.spanCount = columns
                if (anchor >= 0 && !revealSelectedTab) grid.scrollToPosition(anchor)
            }
        }

        return adapter
    }

    private fun toggleTabLayout() {
        val ui = _binding ?: return
        val adapter = listAdapter ?: return
        if (ui.tabSearchRow.isVisible) return
        val tray = ui.tabsTray
        val visible = (tray.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()
        val anchor = visible?.takeIf { it in adapter.currentList.indices }
            ?: adapter.currentList.indexOfFirst { it.selected }.takeIf { it >= 0 }
        val showGrid = !adapter.showsGrid
        val preferences = UserPreferences(requireContext())
        adapter.setGridMode(showGrid)
        applyTabLayout(tray, showGrid, preferences.stackFromBottom)
        preferences.showTabsInGrid = showGrid
        anchor?.let(tray::scrollToPosition)
        scheduleViewportUpdate()
    }

    private fun applyTabLayout(tray: RecyclerView, showGrid: Boolean, stackFromBottom: Boolean) {
        tray.layoutManager = if (showGrid) {
            GridLayoutManager(tray.context, tabGridColumns(tray)).apply { reverseLayout = stackFromBottom }
        } else {
            LinearLayoutManager(tray.context).apply { stackFromEnd = stackFromBottom }
        }
        binding.toolbar.menu.findItem(R.id.changeTabLayout).setTitle(
            if (showGrid) R.string.jian_tabs_switch_to_list else R.string.jian_tabs_switch_to_grid,
        )
    }

    private fun tabGridColumns(tray: RecyclerView): Int {
        val available = tray.width - tray.paddingLeft - tray.paddingRight
        val titleSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, tray.resources.displayMetrics)
        val minimumCardWidth = JianChromeStyle.dp(tray.context, 78) + ceil(titleSize * 5).toInt()
        return if (available / 2 >= minimumCardWidth) 2 else 1
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::configuration.isInitialized) outState.putBoolean(PRIVATE_GROUP, privateGroup)
    }

    override fun onDestroyView() {
        clearCloseFeedback()
        tabActionsPopup?.dismiss()
        orderDialog?.dismiss()
        orderDialog = null
        tabActionDialog?.dismiss()
        tabActionDialog = null
        listAdapter?.onVisibleCountChanged = {}
        listAdapter = null
        searchReturnTabId = null
        resetSearchScroll = false
        searchStartedHalfExpanded = false
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val PRIVATE_GROUP = "private_group"
        private const val MIN_ROW_WIDTH_FOR_SEARCH_ICON_DP = 312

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
