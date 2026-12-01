package com.cookiejarapps.android.smartcookieweb.browser.home

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Display.FLAG_SECURE
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.ConstraintSet.BOTTOM
import androidx.constraintlayout.widget.ConstraintSet.PARENT_ID
import androidx.constraintlayout.widget.ConstraintSet.TOP
import androidx.core.view.isVisible
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BrowserDirection
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.addons.AddonsActivity
import com.cookiejarapps.android.smartcookieweb.browser.BrowsingMode
import com.cookiejarapps.android.smartcookieweb.settings.HomepageBackgroundChoice
import com.cookiejarapps.android.smartcookieweb.browser.toolbar.ToolbarGestureHandler
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutDatabase
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutEntity
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutGridAdapter
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentHomeBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.ext.nav
import com.cookiejarapps.android.smartcookieweb.history.HistoryActivity
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.HomepageChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Request
import mozilla.components.lib.fetch.httpurlconnection.HttpURLConnectionClient
import mozilla.components.ui.tabcounter.TabCounterMenu
import org.mozilla.gecko.util.ThreadUtils
import com.cookiejarapps.android.smartcookieweb.components.toolbar.ToolbarPosition
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianBrowserChrome
import com.cookiejarapps.android.smartcookieweb.components.toolbar.BrowserToolbarViewInteractor
import com.cookiejarapps.android.smartcookieweb.components.toolbar.ToolbarMenu


@ExperimentalCoroutinesApi
class HomeFragment : Fragment() {
    private var database: ShortcutDatabase? = null

    private val args by navArgs<HomeFragmentArgs>()
    private lateinit var bundleArgs: Bundle

    private val browsingModeManager get() = (activity as BrowserActivity).browsingModeManager

    private val store: BrowserStore
        get() = components.store

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private var homeChrome: JianBrowserChrome? = null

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
        if (preferences.toolbarPosition == ToolbarPosition.TOP.ordinal) {
            val toolbarId = binding.jianHomeToolbar.id
            val contentId = binding.homeContent.id
            ConstraintSet().apply {
                clone(binding.homeLayout)
                clear(toolbarId, BOTTOM)
                connect(toolbarId, TOP, PARENT_ID, TOP)
                connect(contentId, TOP, toolbarId, BOTTOM)
                connect(contentId, BOTTOM, PARENT_ID, BOTTOM)
                applyTo(binding.homeLayout)
            }
        }

        binding.shortcutHeader.isVisible = preferences.showShortcuts
        binding.homeSearch.apply {
            background = JianChromeStyle.background(context, radius = 24, tone = JianChromeStyle.Tone.System)
            stateListAnimator = null
            letterSpacing = 0f
            setOnClickListener { navigateToSearch() }
        }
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

                    GlobalScope.launch {
                        val response = client.fetch(request)
                        response.use {
                            val bitmap = it.body.useStream { stream -> BitmapFactory.decodeStream(stream) }
                            ThreadUtils.runOnUiThread {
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
            }
            HomepageBackgroundChoice.GALLERY.ordinal -> {
                val uri = UserPreferences(requireContext()).homepageBackgroundUrl
                if(uri != ""){
                    if(activity != null) {
                        val contentResolver = requireContext().contentResolver
                        val bitmap = try {
                            MediaStore.Images.Media.getBitmap(contentResolver, Uri.parse(uri))
                        } catch (e: Exception) {
                            null
                        }

                        val customBackground = if(bitmap != null) {
                            object : BitmapDrawable(resources, bitmap) {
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
                                    val dst =
                                        Rect(left, top, left + scaledWidth, top + scaledHeight)

                                    canvas.drawBitmap(bitmap, src, dst, paint)
                                }
                            }
                        } else null

                        customBackground?.gravity = Gravity.CENTER

                        binding.homeLayout.background = customBackground
                    }
                }
            }
        }

        binding.shortcutGrid.setOnItemClickListener { _, _, position, _ ->
            val shortcut = binding.shortcutGrid.adapter.getItem(position) as? ShortcutEntity
            shortcut?.url?.let { url ->
                (requireActivity() as BrowserActivity).openToBrowserAndLoad(
                    searchTermOrURL = url,
                    newTab = false,
                    from = BrowserDirection.FromHome,
                )
            }
        }

        binding.shortcutGrid.setOnItemLongClickListener { _, _, position, _ ->
            val items = arrayOf(resources.getString(R.string.edit_shortcut), resources.getString(R.string.delete_shortcut))

            AlertDialog.Builder(requireContext())
                .setTitle(resources.getString(R.string.edit_shortcut))
                .setItems(items) { _, which ->
                    when(which){
                        0 -> showEditShortcutDialog(position, binding.shortcutGrid.adapter as ShortcutGridAdapter)
                        1 -> deleteShortcut(binding.shortcutGrid.adapter.getItem(position) as ShortcutEntity, binding.shortcutGrid.adapter as ShortcutGridAdapter)
                    }
                }
                .show()

            return@setOnItemLongClickListener true
        }

        return view
    }

    private fun loadShortcuts() {
        val shortcutDb = ShortcutDatabase.get(requireContext()).also { database = it }
        viewLifecycleOwner.lifecycleScope.launch {
            val shortcuts = withContext(Dispatchers.IO) { shortcutDb.shortcutDao().getAll().toMutableList() }
            val adapter = ShortcutGridAdapter(requireContext(), shortcuts)
            binding.shortcutGrid.adapter = adapter
            binding.addShortcut.setOnClickListener { showCreateShortcutDialog(adapter) }
            binding.addShortcut.isEnabled = true
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        homeChrome?.dismissMenu()
    }

    private fun showEditShortcutDialog(position: Int, adapter: ShortcutGridAdapter){
        val builder: AlertDialog.Builder = AlertDialog.Builder(requireContext())
        builder.setTitle(resources.getString(R.string.edit_shortcut))
        val viewInflated: View = LayoutInflater.from(context).inflate(R.layout.add_shortcut_dialog, view as ViewGroup?, false)
        val url = viewInflated.findViewById<View>(R.id.urlEditText) as EditText
        url.setText(adapter.list[position].url)
        val name = viewInflated.findViewById<View>(R.id.nameEditText) as EditText
        name.setText(adapter.list[position].title)
        builder.setView(viewInflated)

        builder.setPositiveButton(android.R.string.ok) { _, _ ->
            val item = adapter.list[position]
            item.url = url.text.toString()
            item.title = name.text.toString()
            adapter.notifyDataSetChanged()

            GlobalScope.launch {
                database?.shortcutDao()?.update(item)
            }
        }
        builder.setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.cancel() }

        builder.show()
    }

    private fun showCreateShortcutDialog(adapter: ShortcutGridAdapter){
        val builder: AlertDialog.Builder = AlertDialog.Builder(requireContext())
        builder.setTitle(resources.getString(R.string.add_shortcut))
        val viewInflated: View = LayoutInflater.from(context).inflate(R.layout.add_shortcut_dialog, view as ViewGroup?, false)
        val url = viewInflated.findViewById<View>(R.id.urlEditText) as EditText
        val name = viewInflated.findViewById<View>(R.id.nameEditText) as EditText
        builder.setView(viewInflated)

        builder.setPositiveButton(android.R.string.ok) { dialog, _ ->
            dialog.dismiss()
            val list = adapter.list
            list.add(ShortcutEntity(url = url.text.toString(), title = name.text.toString()))
            adapter.list = list
            adapter.notifyDataSetChanged()

            GlobalScope.launch {
                database?.shortcutDao()?.insertAll(ShortcutEntity(url = url.text.toString(), title = name.text.toString()))
            }
        }
        builder.setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.cancel() }

        builder.show()
    }

    private fun deleteShortcut(shortcutEntity: ShortcutEntity, adapter: ShortcutGridAdapter) {
        val list = adapter.list
        list.remove(shortcutEntity)
        adapter.list = list
        adapter.notifyDataSetChanged()

        GlobalScope.launch {
            database?.shortcutDao()?.delete(shortcutEntity)
        }
    }

    @Suppress("LongMethod", "ComplexMethod")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (binding.shortcutHeader.isVisible) loadShortcuts()

        homeChrome = JianBrowserChrome(
            requireContext(), binding.jianHomeToolbar, store, viewLifecycleOwner,
            object : BrowserToolbarViewInteractor {
                override fun onBrowserToolbarClicked() = navigateToSearch()
                override fun onTabCounterClicked() = openTabDrawer()
                override fun onBrowserToolbarMenuItemTapped(item: ToolbarMenu.Item) = handleHomeTool(item)
                override fun onBrowserToolbarPaste(text: String) = navigateToSearch(text)
                override fun onBrowserToolbarPasteAndGo(text: String) = navigateToSearch(text)
                override fun onScrolled(offset: Int) = Unit
            },
            isHomePage = true
        )

        binding.gestureLayout.addGestureListener(
            ToolbarGestureHandler(
                activity = requireActivity(),
                contentLayout = binding.homeLayout,
                tabPreview = binding.tabPreview,
                toolbarLayout = binding.jianHomeToolbar,
                store = components.store,
                selectTabUseCase = components.tabsUseCases.selectTab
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
        homeChrome?.stop()
        homeChrome = null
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

    @SuppressWarnings("ComplexMethod", "LongMethod")
    private fun handleHomeTool(item: ToolbarMenu.Item) {
        val mapped = when (item) {
            ToolbarMenu.Item.NewTab -> HomeMenu.Item.NewTab
            ToolbarMenu.Item.NewPrivateTab -> HomeMenu.Item.NewPrivateTab
            ToolbarMenu.Item.Bookmarks -> HomeMenu.Item.Bookmarks
            ToolbarMenu.Item.History -> HomeMenu.Item.History
            ToolbarMenu.Item.Settings -> HomeMenu.Item.Settings
            is ToolbarMenu.Item.Back -> {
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
                    HomeMenu.Item.NewTab -> {
                        browsingModeManager.mode = BrowsingMode.Normal
                        when(UserPreferences(requireContext()).homepageType){
                            HomepageChoice.VIEW.ordinal -> {
                                components.tabsUseCases.addTab.invoke(
                                    "about:homepage",
                                    selectTab = true
                                )
                            }
                            HomepageChoice.BLANK_PAGE.ordinal -> {
                                components.tabsUseCases.addTab.invoke(
                                    "about:blank",
                                    selectTab = true
                                )
                            }
                            HomepageChoice.CUSTOM_PAGE.ordinal -> {
                                components.tabsUseCases.addTab.invoke(
                                    UserPreferences(requireContext()).customHomepageUrl,
                                    selectTab = true
                                )
                            }
                        }
                    }
                    HomeMenu.Item.NewPrivateTab -> {
                        browsingModeManager.mode = BrowsingMode.Private
                        when(UserPreferences(requireContext()).homepageType){
                            HomepageChoice.VIEW.ordinal -> {
                                components.tabsUseCases.addTab.invoke(
                                    "about:homepage",
                                    selectTab = true,
                                    private = true
                                )
                            }
                            HomepageChoice.BLANK_PAGE.ordinal -> {
                                components.tabsUseCases.addTab.invoke(
                                    "about:blank",
                                    selectTab = true,
                                    private = true
                                )
                            }
                            HomepageChoice.CUSTOM_PAGE.ordinal -> {
                                components.tabsUseCases.addTab.invoke(
                                    UserPreferences(requireContext()).customHomepageUrl,
                                    selectTab = true,
                                    private = true
                                )
                            }
                        }
                    }
                    HomeMenu.Item.Settings -> {
                        (requireActivity() as BrowserActivity).openJianSettings()
                    }
                    HomeMenu.Item.Bookmarks -> {
                        (requireActivity() as BrowserActivity).openJianBookmarks()
                    }
                    HomeMenu.Item.History -> {
                        val settings = Intent(activity, HistoryActivity::class.java)
                        settings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        activity?.startActivity(settings)
                    }
                    HomeMenu.Item.AddonsManager -> {
                        val settings = Intent(activity, AddonsActivity::class.java)
                        settings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        activity?.startActivity(settings)
                    }
                    else -> {}
                }
    }

    private fun openTabDrawer() {
        val drawerLayout = activity?.findViewById<DrawerLayout>(R.id.drawer_layout)
        val tabDrawer = if(UserPreferences(requireContext()).swapDrawers) requireActivity().findViewById<FrameLayout>(R.id.right_drawer) else requireActivity().findViewById<FrameLayout>(R.id.left_drawer)

        if (tabDrawer != null) {
            drawerLayout?.openDrawer(tabDrawer)
        }
    }

    companion object {
        private const val FOCUS_ON_ADDRESS_BAR = "focusOnAddressBar"
    }
}
