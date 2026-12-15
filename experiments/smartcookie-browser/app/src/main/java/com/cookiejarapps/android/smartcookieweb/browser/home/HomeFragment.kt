package com.cookiejarapps.android.smartcookieweb.browser.home

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.Configuration
import android.database.sqlite.SQLiteException
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.ConstraintSet.BOTTOM
import androidx.constraintlayout.widget.ConstraintSet.PARENT_ID
import androidx.constraintlayout.widget.ConstraintSet.TOP
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BrowserDirection
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.addons.AddonsActivity
import com.cookiejarapps.android.smartcookieweb.browser.tabs.TabletTabStrip
import com.cookiejarapps.android.smartcookieweb.browser.CUSTOM_SEARCH_ID
import com.cookiejarapps.android.smartcookieweb.browser.applySelectedSearchEngine
import com.cookiejarapps.android.smartcookieweb.settings.HomepageBackgroundChoice
import com.cookiejarapps.android.smartcookieweb.browser.toolbar.ToolbarGestureHandler
import com.cookiejarapps.android.smartcookieweb.browser.toolbar.ToolbarTabsGestureHandler
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutDatabase
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutEntity
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutGridAdapter
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.displayName
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentHomeBinding
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.ext.nav
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.websiteAddress
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.browser.state.state.selectedOrDefaultSearchEngine
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Request
import mozilla.components.lib.fetch.httpurlconnection.HttpURLConnectionClient
import mozilla.components.lib.state.ext.consumeFlow
import mozilla.components.ui.tabcounter.TabCounterMenu
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianBrowserChrome
import com.cookiejarapps.android.smartcookieweb.components.toolbar.BrowserToolbarViewInteractor
import com.cookiejarapps.android.smartcookieweb.components.toolbar.ToolbarMenu


@ExperimentalCoroutinesApi
class HomeFragment : Fragment() {
    private var shortcutDialog: AlertDialog? = null
    private var shortcutLoadError: Snackbar? = null

    private val args by navArgs<HomeFragmentArgs>()
    private lateinit var bundleArgs: Bundle

    private val browsingModeManager get() = (activity as BrowserActivity).browsingModeManager

    private val store: BrowserStore
        get() = components.store

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private var homeChrome: JianBrowserChrome? = null
    private var tabletTabs: TabletTabStrip? = null

    private fun updateHomeLayout() {
        val wide = resources.getBoolean(R.bool.jian_wide_window)
        binding.homeLibrary.isVisible = wide
        binding.appName.textSize = if (wide) 26f else 20f
        (binding.homeSearchRow.layoutParams as LinearLayout.LayoutParams).topMargin =
            JianChromeStyle.dp(requireContext(), if (wide) 24 else 12)
        val toolbarId = binding.jianHomeToolbar.id
        val contentId = binding.homeContent.id
        ConstraintSet().apply {
            clone(binding.homeLayout)
            constrainMaxWidth(contentId, resources.getDimensionPixelSize(R.dimen.jian_home_content_max_width))
            clear(toolbarId, TOP)
            clear(toolbarId, BOTTOM)
            if (UserPreferences(requireContext()).shouldUseBottomToolbar) {
                connect(toolbarId, BOTTOM, PARENT_ID, BOTTOM)
                connect(contentId, TOP, PARENT_ID, TOP)
                connect(contentId, BOTTOM, toolbarId, TOP)
            } else {
                connect(toolbarId, TOP, PARENT_ID, TOP)
                connect(contentId, TOP, toolbarId, BOTTOM)
                connect(contentId, BOTTOM, PARENT_ID, BOTTOM)
            }
            applyTo(binding.homeLayout)
        }
    }
    private var searchEnginePicker: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bundleArgs = args.toBundle()
    }

    @Suppress("LongMethod")
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        val view = binding.root

        val preferences = UserPreferences(requireContext())
        updateHomeLayout()

        binding.shortcutHeader.isVisible = preferences.showShortcuts
        fun showShortcutGrid(open: Boolean) {
            val chevron = androidx.appcompat.content.res.AppCompatResources.getDrawable(requireContext(), R.drawable.jian_chrome_down)
                ?.let { if (open) android.graphics.drawable.RotateDrawable().apply {
                    drawable = it
                    fromDegrees = 180f
                    toDegrees = 180f
                } else it }
            binding.shortcutName.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null)
            binding.shortcutGrid.isVisible = preferences.showShortcuts && open
        }
        showShortcutGrid(preferences.shortcutDrawerOpen)
        binding.shortcutName.setOnClickListener {
            preferences.shortcutDrawerOpen = !preferences.shortcutDrawerOpen
            showShortcutGrid(preferences.shortcutDrawerOpen)
        }

        when(UserPreferences(requireContext()).homepageBackgroundChoice) {
            HomepageBackgroundChoice.URL.ordinal -> {
                val url = UserPreferences(requireContext()).homepageBackgroundUrl
                if(url != ""){
                    val fullUrl = if(url.startsWith("http")) url else "https://$url"
                    val request = Request(fullUrl)
                    val client = HttpURLConnectionClient()

                    lifecycleScope.launch(Dispatchers.IO) {
                        val bitmap = try {
                            val response = client.fetch(request)
                            response.use { it.body.useStream { stream -> BitmapFactory.decodeStream(stream) } }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                        withContext(Dispatchers.Main.immediate) {
                            if (_binding?.root === view && bitmap != null) {
                                val customBackground = object : BitmapDrawable(resources, bitmap) {
                                    override fun draw(canvas: Canvas) {
                                        val width = bounds.width()
                                        val height = bounds.height()
                                        val bitmapWidth = bitmap.width
                                        val bitmapHeight = bitmap.height

                                        val scale = maxOf(
                                            width.toFloat() / bitmapWidth.toFloat(),
                                            height.toFloat() / bitmapHeight.toFloat()
                                        )

                                        val scaledWidth = (bitmapWidth * scale).toInt()
                                        val scaledHeight = (bitmapHeight * scale).toInt()

                                        val left = (width - scaledWidth) / 2
                                        val top = (height - scaledHeight) / 2

                                        val src = Rect(0, 0, bitmapWidth, bitmapHeight)
                                        val dst = Rect(left, top, left + scaledWidth, top + scaledHeight)

                                        canvas.drawBitmap(bitmap, src, dst, paint)
                                    }
                                }

                                customBackground.gravity = Gravity.CENTER
                                binding.homeLayout.background = customBackground
                            }
                        }
                    }
                }
            }
            HomepageBackgroundChoice.GALLERY.ordinal -> {
                val uri = UserPreferences(requireContext()).homepageBackgroundUrl
                if(uri != ""){
                    if(activity != null) {
                        val contentResolver = requireContext().contentResolver
                        lifecycleScope.launch(Dispatchers.IO) {
                            val bitmap = try {
                                val source = Uri.parse(uri)
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                                val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1600)
                                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                                contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, options) }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                null
                            }
                            withContext(Dispatchers.Main.immediate) {
                                if (_binding?.root === view && bitmap != null) {
                                    val customBackground = object : BitmapDrawable(resources, bitmap) {
                                        override fun draw(canvas: Canvas) {
                                            val width = bounds.width()
                                            val height = bounds.height()
                                            val bitmapWidth = bitmap.width
                                            val bitmapHeight = bitmap.height
                                            val scale = maxOf(
                                                width.toFloat() / bitmapWidth,
                                                height.toFloat() / bitmapHeight,
                                            )
                                            val scaledWidth = (bitmapWidth * scale).toInt()
                                            val scaledHeight = (bitmapHeight * scale).toInt()
                                            val left = (width - scaledWidth) / 2
                                            val top = (height - scaledHeight) / 2
                                            val src = Rect(0, 0, bitmapWidth, bitmapHeight)
                                            val dst = Rect(left, top, left + scaledWidth, top + scaledHeight)
                                            canvas.drawBitmap(bitmap, src, dst, paint)
                                        }
                                    }
                                    customBackground.gravity = Gravity.CENTER
                                    binding.homeLayout.background = customBackground
                                }
                            }
                        }
                    }
                }
            }
        }

        return view
    }

    private fun openShortcut(shortcut: ShortcutEntity) {
        val url = shortcut.url?.takeIf(String::isNotBlank) ?: return
        (requireActivity() as BrowserActivity).openToBrowserAndLoad(
            searchTermOrURL = url,
            newTab = false,
            from = BrowserDirection.FromHome,
        )
    }

    private fun manageShortcut(shortcut: ShortcutEntity) {
        val context = requireContext()
        val options = arrayOf(getString(R.string.edit_shortcut), getString(R.string.delete_shortcut))
        showShortcutDialog(MaterialAlertDialogBuilder(context)
            .setTitle(shortcut.displayName(context))
            .setItems(options) { _, option ->
                if (option == 0) openShortcutEditor(shortcut) else confirmShortcutDelete(shortcut)
            }.create())
    }

    private fun loadShortcuts() {
        shortcutLoadError?.dismiss()
        shortcutLoadError = null
        val home = binding
        val context = requireContext()
        val dao = ShortcutDatabase.get(context).shortcutDao()
        val adapter = (home.shortcutGrid.adapter as? ShortcutGridAdapter)
            ?: ShortcutGridAdapter(context, ::openShortcut, ::manageShortcut, onAdd = { openShortcutEditor() })
                .also { home.shortcutGrid.adapter = it }
        viewLifecycleOwner.lifecycleScope.launch {
            dao.observeAll().catch { error ->
                if (error !is SQLiteException) throw error
                shortcutLoadError = Snackbar.make(home.root, R.string.jian_home_shortcuts_load_failed, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.jian_home_shortcuts_retry) { if (_binding === home) loadShortcuts() }
                    .also { it.show() }
            }.collect { shortcuts ->
                adapter.submitList(shortcuts)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        homeChrome?.dismissMenu()
        if (_binding != null) updateHomeLayout()
        tabletTabs?.updateWindow()
    }

    private fun openShortcutEditor(shortcut: ShortcutEntity? = null) {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val form = LayoutInflater.from(builder.context).inflate(R.layout.add_shortcut_dialog, null, false)
        val name = form.findViewById<EditText>(R.id.nameEditText).apply { setText(shortcut?.title) }
        val url = form.findViewById<EditText>(R.id.urlEditText).apply { setText(shortcut?.url) }
        val urlField = form.findViewById<TextInputLayout>(R.id.shortcut_url_field)
        val feedback = form.findViewById<TextView>(R.id.shortcut_save_error)
        val dialog = builder.setTitle(if (shortcut == null) R.string.add_shortcut else R.string.edit_shortcut)
            .setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_home_shortcut_save, null)
            .create()
        showShortcutDialog(dialog)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val typed = url.text.toString().trim()
            val address = websiteAddress(typed)
            feedback.isVisible = false
            if (address == null) {
                urlField.error = getString(if (typed.isEmpty()) R.string.jian_home_shortcut_url_required
                    else R.string.jian_homepage_url_invalid)
                url.requestFocus()
                return@setOnClickListener
            }
            urlField.error = null
            val title = name.text.toString().trim()
            val dao = ShortcutDatabase.get(requireContext()).shortcutDao()
            val item = shortcut?.copy(url = address, title = title) ?: ShortcutEntity(url = address, title = title)
            name.isEnabled = false
            url.isEnabled = false
            performShortcutChange(dialog, R.string.jian_home_shortcut_save_failed, {
                if (shortcut == null) {
                    dao.insertAll(item)
                    true
                } else dao.update(item) > 0
            }) { error ->
                name.isEnabled = true
                url.isEnabled = true
                feedback.setText(error)
                feedback.isVisible = true
            }
        }
    }

    private fun confirmShortcutDelete(shortcut: ShortcutEntity) {
        val context = requireContext()
        val label = shortcut.displayName(context)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.delete_shortcut)
            .setMessage(label)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_home_shortcut_delete, null)
            .create()
        showShortcutDialog(dialog)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val dao = ShortcutDatabase.get(context).shortcutDao()
            performShortcutChange(dialog, R.string.jian_home_shortcut_delete_failed, {
                dao.delete(shortcut)
                true
            }) { error -> dialog.setMessage(getString(error, label)) }
        }
    }

    private fun showShortcutDialog(dialog: AlertDialog) {
        shortcutDialog?.dismiss()
        shortcutDialog = dialog
        dialog.setOnDismissListener { if (shortcutDialog === dialog) shortcutDialog = null }
        dialog.show()
    }

    private fun performShortcutChange(dialog: AlertDialog, failure: Int, write: () -> Boolean, onFailure: (Int) -> Unit) {
        val confirm = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        val cancel = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
        val action = confirm.text
        confirm.setText(R.string.jian_home_shortcut_working)
        confirm.isEnabled = false
        cancel.isEnabled = false
        dialog.setCancelable(false)
        viewLifecycleOwner.lifecycleScope.launch {
            val error = try {
                if (withContext(Dispatchers.IO) { write() }) null else R.string.jian_home_shortcut_removed
            } catch (_: SQLiteException) {
                failure
            }
            if (error == null) {
                dialog.dismiss()
            } else {
                dialog.setCancelable(true)
                confirm.text = action
                confirm.isEnabled = true
                cancel.isEnabled = true
                onFailure(error)
            }
        }
    }

    @Suppress("LongMethod", "ComplexMethod")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val browser = requireActivity() as BrowserActivity

        if (binding.shortcutHeader.isVisible) loadShortcuts()
        tabletTabs = TabletTabStrip(browser, binding.gestureLayout, binding.homeLayout, viewLifecycleOwner)
        setupHomeSearch()

        homeChrome = JianBrowserChrome(
            requireContext(), binding.jianHomeToolbar, store, viewLifecycleOwner,
            object : BrowserToolbarViewInteractor {
                override fun onBrowserToolbarClicked() = navigateToSearch()
                override fun onTabCounterClicked() = browser.openJianTabs()
                override fun onBrowserToolbarMenuItemTapped(item: ToolbarMenu.Item) = handleHomeTool(item)
                override fun onBrowserToolbarPaste(text: String) = navigateToSearch(text)
                override fun onBrowserToolbarPasteAndGo(text: String) = navigateToSearch(text)
                override fun onScrolled(offset: Int) = Unit
            },
            isHomePage = true
        )

        binding.gestureLayout.addGestureListener(
            ToolbarTabsGestureHandler(binding.jianHomeToolbar, components.store) { browser.openJianTabs() }
        )
        binding.gestureLayout.addGestureListener(
            ToolbarGestureHandler(
                activity = browser,
                contentLayout = binding.homeLayout,
                tabPreview = binding.tabPreview,
                toolbarLayout = binding.jianHomeToolbar,
                store = components.store,
                selectTab = browser::showJianTab,
            )
        )

        if (browsingModeManager.mode.isPrivate) {
            requireActivity().window.addFlags(FLAG_SECURE)
        } else {
            requireActivity().window.clearFlags(FLAG_SECURE)
        }

        if (bundleArgs.getBoolean(FOCUS_ON_ADDRESS_BAR)) {
            navigateToSearch()
        }
    }

    override fun onDestroyView() {
        shortcutLoadError?.dismiss()
        shortcutLoadError = null
        shortcutDialog?.dismiss()
        shortcutDialog = null
        searchEnginePicker?.dismiss()
        searchEnginePicker = null
        homeChrome?.stop()
        homeChrome = null
        tabletTabs = null
        super.onDestroyView()

        _binding = null
        bundleArgs.clear()
        requireActivity().window.clearFlags(FLAG_SECURE)
    }

    private fun navigateToSearch(pastedText: String? = null) {
        val directions =
            HomeFragmentDirections.actionGlobalSearchDialog(
                sessionId = null,
                pastedText = pastedText
            )

        nav(R.id.homeFragment, directions, null)
    }

    private fun setupHomeSearch() {
        val context = requireContext()
        val home = binding
        val browser = requireActivity() as BrowserActivity
        fun libraryAction(label: Int, icon: Int, tone: JianChromeStyle.Tone, action: () -> Unit) {
            val button = TextView(context).apply {
                setText(label)
                textSize = 15f
                setTextColor(context.getColor(tone.ink))
                gravity = Gravity.CENTER
                minimumHeight = JianChromeStyle.dp(context, 48)
                setPadding(0, JianChromeStyle.dp(context, 8), 0, JianChromeStyle.dp(context, 8))
                compoundDrawablePadding = JianChromeStyle.dp(context, 6)
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, JianChromeStyle.badge(context, icon, tone, true, false), null, null)
                background = JianChromeStyle.background(context, 16)
                isFocusable = true
                setOnClickListener { action() }
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.Button::class.java.name
                    }
                }
            }
            home.homeLibrary.addView(button, LinearLayout.LayoutParams(JianChromeStyle.dp(context, 104), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        libraryAction(R.string.jian_browser_bookmarks, R.drawable.jian_chrome_bookmark, JianChromeStyle.Tone.Library, browser::openJianBookmarks)
        libraryAction(R.string.jian_browser_history, R.drawable.jian_chrome_history, JianChromeStyle.Tone.Reading, browser::openJianHistory)
        libraryAction(if (browser.isJianPrivateMode) R.string.jian_downloads_private else R.string.jian_browser_downloads,
            R.drawable.jian_chrome_download, JianChromeStyle.Tone.Download) { JianDownloadsActivity.open(context, browser.isJianPrivateMode) }
        val engineButton = home.homeSearchEngine
        home.homeSearchRow.background = JianChromeStyle.shape(
            context, context.getColor(R.color.jian_browser_address), 24,
        )
        listOf(home.homeSearch, engineButton).forEach { button ->
            button.background = JianChromeStyle.background(context, radius = 24)
            button.stateListAnimator = null
            button.letterSpacing = 0f
        }
        val minimumEngineWidth = JianChromeStyle.dp(context, 48)
        val maximumEngineWidth = JianChromeStyle.dp(context, 128)
        home.homeSearchRow.addOnLayoutChangeListener { row, _, _, _, _, _, _, _, _ ->
            val limit = (row.width / 3).coerceIn(minimumEngineWidth, maximumEngineWidth)
            if (engineButton.maxWidth != limit) engineButton.maxWidth = limit
        }
        home.homeSearch.setOnClickListener { navigateToSearch() }
        engineButton.setOnClickListener { pickHomeSearchEngine() }
        updateHomeEnginePickerState(expanded = false)

        fun showEngine(engine: SearchEngine?) {
            val label = engine?.let(::searchEngineLabel) ?: getString(R.string.search_engine)
            val description = engine?.let { getString(R.string.jian_home_default_search_engine, label) } ?: label
            engineButton.text = label
            engineButton.contentDescription = description
            engineButton.tooltipText = description
        }
        showEngine(store.state.search.selectedOrDefaultSearchEngine)
        consumeFlow(store) { flow ->
            flow.map { it.search.selectedOrDefaultSearchEngine }
                .distinctUntilChanged()
                .collect(::showEngine)
        }
    }

    private fun searchEngineLabel(engine: SearchEngine): String =
        if (engine.id == CUSTOM_SEARCH_ID) getString(R.string.custom) else engine.name

    private fun updateHomeEnginePickerState(expanded: Boolean) {
        val button = _binding?.homeSearchEngine ?: return
        button.isSelected = expanded
        val label = if (expanded) R.string.jian_search_picker_open else R.string.jian_search_picker_closed
        ViewCompat.setStateDescription(button, getString(label))
    }

    private fun pickHomeSearchEngine() {
        if (searchEnginePicker?.isShowing == true) return
        val context = requireContext()
        val search = store.state.search
        val engines = search.applicationSearchEngines
        if (engines.isEmpty()) return
        val builtIn = components.builtInSearchEngines
        val selectedIndex = engines.indexOfFirst { it.id == search.selectedOrDefaultSearchEngine?.id }
        val picker = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_search_choose_default_engine)
            .setSingleChoiceItems(engines.map(::searchEngineLabel).toTypedArray(), selectedIndex) { dialog, index ->
                val preferences = UserPreferences(context)
                val engineId = engines[index].id
                val builtInIndex = builtIn.indexOfFirst { it.id == engineId }
                if (builtInIndex >= 0) {
                    preferences.searchEngineChoice = builtInIndex
                    preferences.customSearchEngine = false
                } else if (engineId == CUSTOM_SEARCH_ID) {
                    preferences.customSearchEngine = true
                } else return@setSingleChoiceItems
                context.applySelectedSearchEngine()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        if ((activity as? BrowserActivity)?.isJianPrivateMode == true) picker.window?.addFlags(FLAG_SECURE)
        picker.setOnDismissListener {
            if (searchEnginePicker !== picker) return@setOnDismissListener
            searchEnginePicker = null
            updateHomeEnginePickerState(expanded = false)
        }
        searchEnginePicker = picker
        updateHomeEnginePickerState(expanded = true)
        picker.show()
    }

    @SuppressWarnings("ComplexMethod", "LongMethod")
    private fun handleHomeTool(item: ToolbarMenu.Item) {
        val mapped = when (item) {
            ToolbarMenu.Item.NewTab -> HomeMenu.Item.NewTab
            ToolbarMenu.Item.NewPrivateTab -> HomeMenu.Item.NewPrivateTab
            ToolbarMenu.Item.Bookmarks -> HomeMenu.Item.Bookmarks
            ToolbarMenu.Item.History -> HomeMenu.Item.History
            ToolbarMenu.Item.Settings -> HomeMenu.Item.Settings
            is ToolbarMenu.Item.Back -> {
                if ((requireActivity() as BrowserActivity).returnToJianHomeSource()) return
                store.state.selectedTab?.takeIf { it.content.canGoBack }?.let {
                    findNavController().navigate(HomeFragmentDirections.actionGlobalBrowser(null))
                    components.sessionUseCases.goBack(it.id)
                }
                return
            }
            is ToolbarMenu.Item.Forward -> {
                store.state.selectedTab?.takeIf { it.content.canGoForward }?.let {
                    findNavController().navigate(HomeFragmentDirections.actionGlobalBrowser(null))
                    components.sessionUseCases.goForward(it.id)
                }
                return
            }
            else -> return // Web-only commands are disabled by the home chrome.
        }
        handleHomeMenuItem(mapped)
    }

    private fun handleHomeMenuItem(item: HomeMenu.Item) {
                when (item) {
                    HomeMenu.Item.NewTab -> (requireActivity() as BrowserActivity).openJianTab(false)
                    HomeMenu.Item.NewPrivateTab -> (requireActivity() as BrowserActivity).openJianTab(true)
                    HomeMenu.Item.Settings -> {
                        (requireActivity() as BrowserActivity).openJianSettings()
                    }
                    HomeMenu.Item.Bookmarks -> {
                        (requireActivity() as BrowserActivity).openJianBookmarks()
                    }
                    HomeMenu.Item.History -> {
                        (requireActivity() as BrowserActivity).openJianHistory()
                    }
                    HomeMenu.Item.AddonsManager -> {
                        val settings = Intent(activity, AddonsActivity::class.java)
                        settings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        activity?.startActivity(settings)
                    }
                    else -> {}
                }
    }

    companion object {
        private const val FOCUS_ON_ADDRESS_BAR = "focusOnAddressBar"
    }
}
