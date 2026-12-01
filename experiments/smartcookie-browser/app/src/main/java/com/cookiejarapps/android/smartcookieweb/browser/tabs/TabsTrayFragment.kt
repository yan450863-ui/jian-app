package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.view.forEach
import androidx.core.widget.doAfterTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import com.cookiejarapps.android.smartcookieweb.ext.alreadyOnDestination
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BrowserDirection
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.BrowsingMode
import com.cookiejarapps.android.smartcookieweb.browser.home.HomeFragmentDirections
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentTabstrayBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.tabstray.TabsTray
import mozilla.components.browser.thumbnails.loader.ThumbnailLoader
import mozilla.components.feature.tabs.tabstray.TabsFeature
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper


// A fragment for displaying the tabs tray.

class TabsTrayFragment : Fragment() {
    private val tabsFeature: ViewBoundFeatureWrapper<TabsFeature> = ViewBoundFeatureWrapper()

    lateinit var configuration: Configuration

    private var _binding: FragmentTabstrayBinding? = null
    private val binding get() = _binding!!
    private var listAdapter: TabListAdapter? = null
    private var orderDialog: AlertDialog? = null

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
        configuration = Configuration(if (browser.isJianPrivateMode) BrowserTabType.PRIVATE else BrowserTabType.NORMAL)

        binding.newTab.setOnClickListener {
            closeTabsTray()
            browser.openJianTab()
        }
        binding.privateModeSwitch.setOnClickListener {
            binding.privateModeSwitch.isChecked = browser.isJianPrivateMode
            browser.toggleJianPrivateMode()
        }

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
                val message = if (current.tabSearchInput.text.isNullOrBlank()) R.string.jian_tabs_empty
                    else R.string.jian_tabs_search_empty
                if (current.tabSearchEmpty.tag != message) {
                    current.tabSearchEmpty.tag = message
                    current.tabSearchEmpty.setText(message)
                }
                current.tabSearchEmpty.isVisible = count == 0
                current.tabsTray.visibility = if (count == 0) View.INVISIBLE else View.VISIBLE
                updateSortAvailability()
            }
        }
        binding.tabSearchInput.minimumHeight = binding.tabSearchClose.layoutParams.height
        binding.tabSearchInput.doAfterTextChanged {
            tabsAdapter.search(it?.toString().orEmpty(), getString(R.string.homepage_title))
            binding.tabSearchEmpty.tag = null
            binding.tabSearchEmpty.setText(
                if (it.isNullOrBlank()) R.string.jian_tabs_empty else R.string.jian_tabs_search_empty,
            )
        }
        binding.tabSearchInput.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                hideSearchKeyboard()
                true
            }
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

        notifyBrowsingModeStateChanged()
        val owner = viewLifecycleOwner
        val store = components.store
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.flow(owner)
                    .map { it.selectedTab?.content?.private }
                    .distinctUntilChanged()
                    .collect { notifyBrowsingModeStateChanged() }
            }
        }
    }

    private fun showTabGroup(isPrivate: Boolean) {
        val next = Configuration(if (isPrivate) BrowserTabType.PRIVATE else BrowserTabType.NORMAL)
        if (configuration != next) {
            orderDialog?.dismiss()
            binding.tabsTray.visibility = View.INVISIBLE
            binding.tabSearchEmpty.isVisible = false
            listAdapter?.setPrivateGroup(isPrivate)
            closeSearch()
        }
        configuration = next
        val activeGroup = configuration
        styleGroup(isPrivate)
        tabsFeature.get()?.filterTabs { it.filterFromConfig(activeGroup) }
        binding.toolbar.menu.findItem(R.id.recentlyClosedTabs).isVisible = !isPrivate
        updateSortAvailability()
    }

    private fun styleGroup(isPrivate: Boolean) {
        val context = requireContext()
        val ink = context.getColor(tabGroupInk(isPrivate))
        val tint = ColorStateList.valueOf(ink)
        binding.toolbar.apply {
            setTitle(if (isPrivate) R.string.jian_tabs_private else R.string.jian_tabs_normal)
            setTitleTextColor(ink)
            setBackgroundColor(context.getColor(tabGroupFill(isPrivate)))
            menu.forEach { if (it.icon != null) it.iconTintList = tint }
            overflowIcon = overflowIcon?.mutate()?.apply { setTint(ink) }
        }
        binding.newTab.imageTintList = tint
        binding.privateModeSwitch.isChecked = isPrivate
    }

    private fun openSearch() {
        val ui = binding
        ui.tabSearchRow.isVisible = true
        updateSortAvailability()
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

    fun closeSearch(): Boolean {
        val ui = _binding ?: return false
        if (!ui.tabSearchRow.isVisible) return false
        if (ui.tabSearchInput.hasFocus()) hideSearchKeyboard()
        ui.tabSearchInput.clearFocus()
        ui.tabSearchRow.isVisible = false
        ui.tabSearchInput.text?.clear()
        updateSortAvailability()
        return true
    }

    private fun updateSortAvailability() {
        val ui = _binding ?: return
        ui.toolbar.menu.findItem(R.id.sortTabs).isEnabled = !ui.tabSearchRow.isVisible &&
            components.store.state.tabs.count { it.filterFromConfig(configuration) } > 1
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
        val activeGroup = configuration
        val state = components.store.state
        val tabs = state.tabs.filter { it.filterFromConfig(activeGroup) }
        val selected = tabs.firstOrNull { it.id == state.selectedTabId }
        val commands = buildList<Pair<Int, () -> Unit>> {
            if (selected != null) {
                add(R.string.close_current_tab to { closeTabs(listOf(selected.id)) })
                if (tabs.size > 1) add(R.string.jian_tabs_close_others to {
                    closeTabs(tabs.filterNot { it.id == selected.id }.map { it.id })
                })
            }
            if (tabs.size > 1 || tabs.isNotEmpty() && selected == null) {
                add(R.string.jian_tabs_close_group to { closeTabs(tabs.map { it.id }) })
            }
            add(R.string.jian_tabs_exit to { activity?.finishAndRemoveTask() })
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.jian_tabs_close)
            .setItems(commands.map { getText(it.first) }.toTypedArray()) { _, index ->
                commands[index].second()
            }
            .show()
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
            components.tabsUseCases.selectTab(nextId)
        }
        components.tabsUseCases.removeTabs(closing.map { it.id })
        if (nextId != null) showSelectedTab(nextId)
    }

    private fun showRecentlyClosed() {
        val history = components.recentlyClosed.snapshot()
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.jian_tabs_recent)
            .setNegativeButton(android.R.string.cancel, null)
        if (history.isEmpty()) {
            builder.setMessage(R.string.jian_tabs_recent_empty)
        } else {
            builder.setItems(history.map { it.state.title.ifBlank { it.state.url } }.toTypedArray()) { _, index ->
                val tab = components.recentlyClosed.take(history[index].state.id) ?: return@setItems
                components.tabsUseCases.restore(listOf(tab))
                components.tabsUseCases.selectTab(tab.state.id)
                closeTabsTray()
                showSelectedTab(tab.state.id)
            }
        }
        builder.show()
    }

    private fun showSelectedTab(id: String) {
        val activity = activity as? BrowserActivity ?: return
        val store = components.store
        viewLifecycleOwner.lifecycleScope.launch {
            val selected = withTimeoutOrNull(5000) { store.flow(viewLifecycleOwner).first { it.selectedTabId == id } }
                ?.selectedTab ?: return@launch
            if (store.state.selectedTabId != id || !isAdded) return@launch
            val navigation = activity.findNavController(R.id.container)
            if (selected.content.url == "about:homepage") {
                if (!navigation.alreadyOnDestination(R.id.homeFragment)) {
                    navigation.navigate(HomeFragmentDirections.actionGlobalHome(focusOnAddressBar = false))
                }
            } else {
                activity.openToBrowser(BrowserDirection.FromGlobal)
            }
            val mode = BrowsingMode.fromBoolean(selected.content.private)
            if (activity.browsingModeManager.mode != mode) activity.browsingModeManager.mode = mode
        }
    }

    private fun closeTabsTray() {
        val drawerLayout = activity?.findViewById<DrawerLayout>(R.id.drawer_layout)
        val tabsDrawer = if(UserPreferences(requireContext()).swapDrawers) requireActivity().findViewById<FrameLayout>(R.id.right_drawer) else requireActivity().findViewById<FrameLayout>(R.id.left_drawer)

        if (tabsDrawer != null) {
            drawerLayout?.closeDrawer(tabsDrawer)
        }
    }

    private fun createTabsTray(): TabListAdapter {
        val thumbnailLoader = ThumbnailLoader(components.thumbnailStorage)

        val adapter = TabListAdapter(
            thumbnailLoader = thumbnailLoader,
            delegate = object : TabsTray.Delegate {
                override fun onTabSelected(tab: TabSessionState, source: String?) {
                    if (!tab.filterFromConfig(configuration)) return
                    components.tabsUseCases.selectTab(tab.id)
                    closeTabsTray()
                    showSelectedTab(tab.id)
                }

                override fun onTabClosed(tab: TabSessionState, source: String?) {
                    if (!tab.filterFromConfig(configuration)) return
                    closeTabs(listOf(tab.id))
                }
            }
        )
        adapter.setPrivateGroup(configuration.browserTabType == BrowserTabType.PRIVATE)

        binding.tabsTray.adapter = adapter
        val layoutManager = if (UserPreferences(requireContext()).showTabsInGrid) GridLayoutManager(
            context,
            2
        ) else LinearLayoutManager(context)
        if (UserPreferences(requireContext()).showTabsInGrid) layoutManager.reverseLayout =
            UserPreferences(
                requireContext()
            ).stackFromBottom
        else layoutManager.stackFromEnd = UserPreferences(
            requireContext()
        ).stackFromBottom
        binding.tabsTray.layoutManager = layoutManager

        return adapter
    }

    fun notifyBrowsingModeStateChanged() {
        if (_binding == null) return
        val browser = activity as? BrowserActivity ?: return
        showTabGroup(browser.isJianPrivateMode)
    }

    override fun onDestroyView() {
        orderDialog?.dismiss()
        orderDialog = null
        listAdapter?.onVisibleCountChanged = {}
        listAdapter = null
        _binding = null
        super.onDestroyView()
    }
}

enum class BrowserTabType { NORMAL, PRIVATE }

data class Configuration(val browserTabType: BrowserTabType)

fun TabSessionState.filterFromConfig(configuration: Configuration): Boolean {
    val isPrivate = configuration.browserTabType == BrowserTabType.PRIVATE

    return content.private == isPrivate
}
