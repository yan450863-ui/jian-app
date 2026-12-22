// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.children
import androidx.core.view.updatePaddingRelative
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelProvider
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.browser.spaces.showBrowseSpaces
import com.cookiejarapps.android.smartcookieweb.addons.JianAddon
import com.cookiejarapps.android.smartcookieweb.addons.JianScriptTools
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui.AddBookmarkSiteDialog
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutDatabase
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutEntity
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity
import com.cookiejarapps.android.smartcookieweb.offline.OfflineCapture
import com.cookiejarapps.android.smartcookieweb.offline.OfflineLibraryActivity
import com.cookiejarapps.android.smartcookieweb.offline.offlineCopySource
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.media.MediaSniffer
import com.cookiejarapps.android.smartcookieweb.media.VideoToolbar
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.cookiejarapps.android.smartcookieweb.utils.copyCleanLink
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.engine.gecko.GeckoEngineView
import mozilla.components.browser.state.selector.findCustomTabOrSelectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.toolbar.BrowserToolbar
import mozilla.components.browser.toolbar.display.DisplayToolbar
import mozilla.components.concept.engine.EngineView
import mozilla.components.concept.toolbar.Toolbar
import mozilla.components.feature.tabs.toolbar.TabCounterToolbarButton
import mozilla.components.lib.state.ext.flow
import mozilla.components.lib.state.ext.flowScoped
import mozilla.components.support.base.feature.LifecycleAwareFeature
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.ScreenLength
import mozilla.components.browser.toolbar.R as BrowserToolbarResources
import mozilla.components.ui.icons.R as Icons
import mozilla.components.ui.tabcounter.R as TabCounterResources

/**
 * Five areas around the existing AC URL/security view. Invoke after the old default actions
 * are omitted. Reuses BrowserToolbarViewInteractor -> menu controller -> AC use cases.
 */
class JianBrowserChrome(
    private val context: Context,
    private val toolbar: BrowserToolbar,
    private val store: BrowserStore,
    private val owner: LifecycleOwner,
    private val interactor: BrowserToolbarViewInteractor,
    private val sessionId: String? = null,
    private val isHomePage: Boolean = false,
    private val pageEngineView: EngineView? = null,
) : LifecycleAwareFeature, DefaultLifecycleObserver {
    private var scope: CoroutineScope? = null
    private var toolbox: OpenToolbox? = null
    private val video = if (isHomePage || sessionId != null) null else VideoToolbar(toolbar,
        store.flow().map { it.findCustomTabOrSelectedTab(sessionId) as? TabSessionState }) {
        currentSession as? TabSessionState
    }
    private var historyLookup: Job? = null
    private var tabCounterView: View? = null
    private val addressBackground = toolbar.findViewById<View>(BrowserToolbarResources.id.mozac_browser_toolbar_background)
    private val addressOrigin = toolbar.findViewById<View>(BrowserToolbarResources.id.mozac_browser_toolbar_origin_view)
    private val defaultAddressPaddingEnd = addressOrigin?.paddingEnd ?: 0
    private var appliedAddressInset = -1
    private val addressLayoutListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        updateAddressSpacing(view.width)
    }
    private val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<BrowserActivity>().firstOrNull()
    private val panel = JianToolPanel(context,
        currentTools = { tools(store.state) },
        isPrivate = { privateMode },
        onSettings = { interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Settings) },
        onExit = {
            com.cookiejarapps.android.smartcookieweb.media.PreviewCache.clear(context)
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()?.finishAndRemoveTask()
        })
    private val currentSession get() = store.state.findCustomTabOrSelectedTab(sessionId)
    private val navigationHistory = JianTabNavigationHistory(context) { currentSession }
    private val translationMemory = activity?.let { ViewModelProvider(it)[JianTranslationMemory::class.java] }
        ?: JianTranslationMemory()
    private val translation = JianPageTranslation(toolbar, store, { context.components.engine }, translationMemory) { currentSession }
    private fun canReturnToHomeSource(state: BrowserState) = isHomePage && activity?.canReturnToJianHomeSource(state) == true

    private val back = NavigationAction(R.drawable.jian_chrome_chevron_back,
        label = { if (canReturnToHomeSource(store.state)) R.string.jian_home_return_to_page else R.string.jian_browser_back },
        enabled = { currentSession?.content?.canGoBack == true || canReturnToHomeSource(store.state) },
        canHold = { currentSession?.content?.canGoBack == true },
        holdLabel = R.string.jian_tab_history_back,
        hold = { showNavigationHistory(forward = false) }) {
        interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Back(false))
    }
    private val forward = NavigationAction(R.drawable.jian_chrome_chevron_forward,
        { R.string.jian_browser_forward }, { currentSession?.content?.canGoForward == true },
        holdLabel = R.string.jian_tab_history_forward,
        hold = { showNavigationHistory(forward = true) }) {
        interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Forward(false))
    }
    private val tabs = object : TabCounterToolbarButton(
        lifecycleOwner = owner,
        showTabs = interactor::onTabCounterClicked,
        store = store,
        showMaskInPrivateMode = false
    ) {
        override fun createView(parent: ViewGroup): View = super.createView(parent).apply {
            tabCounterView = this
            updateTabCounterAccessibility(store.state)
            background = actionFeedback(context)
            if (sessionId == null && activity != null) {
                setOnLongClickListener {
                    activity.openJianTab()
                    true
                }
            }
            minimumWidth = JianChromeStyle.dp(context, 48)
            minimumHeight = JianChromeStyle.dp(context, 48)
            stateListAnimator = null
            elevation = 0f
            val ink = context.getColor(R.color.jian_browser_ink)
            findViewById<ImageView>(TabCounterResources.id.counter_box)?.apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                contentDescription = null
                imageTintList = ColorStateList.valueOf(ink)
                layoutParams = layoutParams.apply {
                    width = JianChromeStyle.dp(context, ACTION_ICON_SIZE)
                    height = width
                }
            }
            findViewById<TextView>(TabCounterResources.id.counter_text)?.apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setTextColor(ink)
                includeFontPadding = false
                gravity = Gravity.CENTER
                maxLines = 1
                val frontPageInterior = JianChromeStyle.dp(context, 15)
                layoutParams = (layoutParams as ViewGroup.MarginLayoutParams).apply {
                    width = frontPageInterior
                    height = frontPageInterior
                    bottomMargin = 0
                }
                val minimumSize = JianChromeStyle.dp(context, 8)
                val preferredSize = textSize.roundToInt().coerceAtLeast(minimumSize + 1)
                setAutoSizeTextTypeUniformWithConfiguration(minimumSize, preferredSize, 1, TypedValue.COMPLEX_UNIT_PX)
                val frontPageOffset = ACTION_ICON_SIZE / 24f * resources.displayMetrics.density
                translationX = -frontPageOffset
                translationY = frontPageOffset
            }
        }
    }

    private fun updateTabCounterAccessibility(state: BrowserState) {
        val view = tabCounterView ?: return
        val privateGroup = state.findCustomTabOrSelectedTab(sessionId)?.content?.private ?: privateMode
        val count = state.tabs.count { it.content.private == privateGroup }
        val label = context.getString(if (privateGroup) R.string.jian_browser_private_tabs else R.string.jian_browser_tabs, count)
        if (label == view.contentDescription && label == view.tooltipText) return
        view.contentDescription = label
        view.tooltipText = view.contentDescription
        if (sessionId == null && activity != null) {
            ViewCompat.replaceAccessibilityAction(view, AccessibilityActionCompat.ACTION_LONG_CLICK,
                context.getString(if (privateGroup) R.string.jian_tabs_new_private_tab else R.string.jian_tabs_new_tab)
            ) { host, _ -> host.performLongClick() }
        }
    }
    private val menu = NavigationAction(R.drawable.jian_chrome_menu,
        { R.string.jian_browser_tools }, { true }) { panel.showTools(tools(store.state)) }
    private val home = NavigationAction(R.drawable.ic_home, { R.string.jian_browser_home }, { true }) {
        interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Home)
    }
    private val reload = NavigationAction(R.drawable.jian_chrome_reload, { R.string.jian_browser_reload }, { true }) {
        interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Reload(false))
    }
    private val stopLoading = NavigationAction(R.drawable.jian_chrome_stop, { R.string.jian_browser_stop }, { true }) {
        interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Stop)
    }
    private var pageAction: NavigationAction? = null
    private val windowListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePageActions() }

    private fun updatePageActions() {
        val page = currentSession
        val show = !isHomePage && sessionId == null && page != null && toolbar.resources.getBoolean(R.bool.jian_wide_window) &&
            toolbar.width >= JianChromeStyle.dp(context, 560)
        val next = when {
            !show -> null
            page?.content?.loading == true -> stopLoading
            else -> reload
        }
        if (next === pageAction) return
        val old = pageAction
        if (old == null) toolbar.addNavigationAction(home) else toolbar.removeNavigationAction(old)
        if (next == null) toolbar.removeNavigationAction(home) else toolbar.addNavigationAction(next)
        pageAction = next
        toolbar.invalidateActions()
    }

    init {
        toolbar.display.menuBuilder = null
        toolbar.display.menuController = null
        toolbar.addNavigationAction(back)
        toolbar.addNavigationAction(forward)
        toolbar.addOnLayoutChangeListener(windowListener)
        toolbar.addBrowserAction(tabs)
        toolbar.addBrowserAction(menu)
        toolbar.elevation = 0f
        toolbar.setBackgroundColor(JianChromeStyle.color(context, R.color.jian_browser_surface))
        updateAddressSpacing(addressBackground?.takeIf { it.isLaidOut }?.width)
        addressBackground?.addOnLayoutChangeListener(addressLayoutListener)
        val ink = JianChromeStyle.color(context, R.color.jian_browser_ink)
        val muted = JianChromeStyle.color(context, R.color.jian_browser_muted)
        toolbar.display.colors = toolbar.display.colors.copy(text = ink, title = ink, hint = muted,
            menu = ink, siteInfoIconSecure = ink, siteInfoIconInsecure = ink, emptyIcon = muted)
        toolbar.display.indicators = listOf(DisplayToolbar.Indicators.SECURITY,
            DisplayToolbar.Indicators.EMPTY, DisplayToolbar.Indicators.HIGHLIGHT)
        if (isHomePage) {
            toolbar.url = ""
            toolbar.display.hint = context.getString(R.string.jian_browser_search)
            toolbar.display.icons = toolbar.display.icons.copy(
                emptyIcon = ContextCompat.getDrawable(context, R.drawable.jian_chrome_search))
            toolbar.display.onUrlClicked = {
                interactor.onBrowserToolbarClicked()
                false
            }
        }
        // AC's action containers already allocate 48dp; its nested site button defaults to 40dp.
        toolbar.findViewById<View>(BrowserToolbarResources.id.mozac_browser_toolbar_site_info_indicator)?.apply {
            contentDescription = context.getString(R.string.jian_site_information)
            layoutParams = (layoutParams as ConstraintLayout.LayoutParams).apply {
                width = JianChromeStyle.dp(context, 48)
                height = JianChromeStyle.dp(context, 48)
                topMargin = JianChromeStyle.dp(context, 4)
            }
        }
        owner.lifecycle.addObserver(this)
    }

    private fun updateAddressSpacing(width: Int?) {
        val fullInset = JianChromeStyle.dp(context, 8)
        val horizontalInset = when {
            width == null || width >= JianChromeStyle.dp(context, 144) -> fullInset
            width >= JianChromeStyle.dp(context, 120) -> JianChromeStyle.dp(context, 4)
            else -> 0
        }
        if (appliedAddressInset == horizontalInset) return
        appliedAddressInset = horizontalInset

        val verticalInset = JianChromeStyle.dp(context, 2)
        val fill = context.getColor(R.color.jian_browser_address)
        toolbar.display.setUrlBackground(InsetDrawable(JianChromeStyle.shape(context, fill, 18),
            horizontalInset, verticalInset, horizontalInset, verticalInset))
        val padding = horizontalInset + JianChromeStyle.dp(context, 4)
        addressOrigin?.updatePaddingRelative(
            end = if (horizontalInset == fullInset) maxOf(padding, defaultAddressPaddingEnd) else padding,
        )
    }

    override fun start() {
        if (scope != null) return
        scope = store.flowScoped(dispatcher = Dispatchers.Main) { flow ->
            flow.map { state ->
                val tab = state.findCustomTabOrSelectedTab(sessionId)
                listOf(tab?.id, state.tabs.size, tab?.content?.canGoBack, tab?.content?.canGoForward,
                    tab?.content?.loading, tab?.content?.url, tab?.content?.private,
                    (tab as? TabSessionState)?.readerState,
                    tab?.translationsState, tab?.translationsState?.translationEngineState?.let(System::identityHashCode),
                    tab?.engineState?.engineSession, tab?.engineState?.crashed,
                    tab?.content?.history, tab?.content?.loadRequest,
                    tab?.extensionState, state.extensions, tab?.content?.webAppManifest, tab?.content?.securityInfo,
                    canReturnToHomeSource(state))
            }.distinctUntilChanged().collect {
                if (!isHomePage && translationMemory.enabled && !translation.isAutoEnabled) scope?.let(translation::open)
                translation.onSessionChanged(currentSession)
                navigationHistory.invalidate()
                updatePageActions()
                updateTabCounterAccessibility(store.state)
                toolbar.invalidateActions()
                if (panel.isShowing) panel.updateTools(tools(store.state))
                toolbox?.refresh?.invoke()
            }
        }
        scope?.let { video?.start(it) }
        if (video != null) scope?.launch {
            context.components.mediaSniffer.videoEvents.collect { event ->
                val tab = currentSession
                if (event.action == "toolbox" && toolbar.hasWindowFocus() && toolbar.isShown &&
                    event.session === tab?.engineState?.engineSession && event.url == tab?.content?.url) showToolbox()
            }
        }
        if (!isHomePage && translationMemory.enabled) scope?.let(translation::open)
        toolbar.invalidateActions()
    }

    override fun stop() {
        scope?.cancel()
        scope = null
        video?.stop()
        dismissMenu()
        translation.detach()
    }

    fun dismissMenu() {
        panel.dismiss()
        historyLookup?.cancel()
        historyLookup = null
        navigationHistory.dismiss()
        toolbox?.dialog?.dismiss()
        toolbox = null
        video?.dismiss()
    }

    override fun onStart(owner: LifecycleOwner) = start()

    override fun onStop(owner: LifecycleOwner) = stop()

    override fun onDestroy(owner: LifecycleOwner) {
        stop()
        addressBackground?.removeOnLayoutChangeListener(addressLayoutListener)
        toolbar.removeOnLayoutChangeListener(windowListener)
        pageAction?.let {
            toolbar.removeNavigationAction(it)
            toolbar.removeNavigationAction(home)
        }
        toolbar.removeNavigationAction(back)
        toolbar.removeNavigationAction(forward)
        toolbar.removeBrowserAction(tabs)
        toolbar.removeBrowserAction(menu)
        tabCounterView = null
        owner.lifecycle.removeObserver(this)
    }

    private val privateMode get() = currentSession?.content?.private ?: (activity?.isJianPrivateMode == true)

    private fun item(key: String, label: Int, icon: Int, action: ToolbarMenu.Item) =
        JianToolPanel.Tool(key, context.getString(label), icon) {
            interactor.onBrowserToolbarMenuItemTapped(action)
        }

    private fun tools(state: BrowserState): List<JianToolPanel.Tool> {
        val tab = state.findCustomTabOrSelectedTab(sessionId) as? TabSessionState
        val webpage = !isHomePage && tab != null && JianPageTranslation.isWebPage(tab.content.url)
        val canTranslate = webpage && tab?.readerState?.active == false
        val translated = canTranslate && tab?.translationsState?.isTranslated == true
        val autoTranslating = canTranslate && translation.isAutoEnabled
        val loading = tab?.content?.loading == true
        val quick = if (sessionId != null || activity == null) emptyList() else listOfNotNull(
            item("reload", if (!isHomePage && loading) R.string.jian_browser_stop else R.string.jian_browser_reload,
                if (loading) R.drawable.jian_chrome_stop else R.drawable.jian_chrome_reload,
                if (loading) ToolbarMenu.Item.Stop else ToolbarMenu.Item.Reload(false)).copy(enabled = !isHomePage && tab?.engineState?.crashed == false),
            JianToolPanel.Tool("web-video", context.getString(R.string.jian_browser_sniffer),
                Icons.drawable.mozac_ic_play_fill_24, enabled = video != null && tab != null && MediaSniffer.canOpen(tab),
                selected = context.components.mediaSniffer.enabled.value, toggle = true,
                longAction = if (context.components.mediaSniffer.enabled.value) ({ video?.open() }) else null,
                longActionLabel = R.string.jian_view_resources) { video?.toggle() },
            if (privateMode) null else JianToolPanel.Tool("block-ads", context.getString(R.string.jian_block_ads),
                R.drawable.jian_chrome_shield, enabled = webpage && tab?.readerState?.active == false,
                longAction = { JianScriptTools.open(context, JianAddon.BlockAds) },
                selected = webpage && state.extensions[JianAddon.BlockAds.id]?.enabled == true,
                toggle = true, longActionLabel = R.string.jian_addon_options) { toggleAdBlocking() },
            item("find", R.string.jian_browser_find, R.drawable.jian_chrome_search,
                ToolbarMenu.Item.FindInPage).copy(enabled = webpage),
            item("share", R.string.jian_browser_share, R.drawable.jian_chrome_share,
                ToolbarMenu.Item.Share).copy(enabled = webpage),
        )
        return quick + listOfNotNull(
            item("bookmarks", R.string.jian_browser_bookmarks, R.drawable.jian_chrome_bookmark, ToolbarMenu.Item.Bookmarks),
            JianToolPanel.Tool("new-bookmark", context.getString(R.string.jian_new_bookmark),
                R.drawable.jian_chrome_bookmark_add, enabled = webpage && !privateMode && tab != null &&
                    !tab.content.loading && canBookmark(tab.content.url)) {
                tab?.let { saveBookmark(it.id, it.content.url) }
            },
            item("history", R.string.jian_browser_history, R.drawable.jian_chrome_history, ToolbarMenu.Item.History),
            JianToolPanel.Tool("downloads", context.getString(
                if (privateMode) R.string.jian_downloads_private else R.string.jian_browser_downloads),
                R.drawable.jian_chrome_download) {
                JianDownloadsActivity.open(context, privateMode)
            },
            item("home", R.string.jian_browser_home, R.drawable.ic_home, ToolbarMenu.Item.Home)
                .copy(enabled = !isHomePage && sessionId == null),
            JianToolPanel.Tool("translate", context.getString(R.string.jian_browser_translate),
                R.drawable.jian_chrome_translate,
                enabled = canTranslate && sessionId == null,
                selected = canTranslate && (autoTranslating || translated), toggle = true,
                stateDescription = when {
                    autoTranslating -> R.string.jian_translation_auto_active
                    translated -> R.string.jian_translation_page_translated
                    else -> null
                },
                longAction = { scope?.let(translation::chooseSettings) },
                longActionLabel = R.string.jian_translation_target) {
                scope?.let(translation::toggle)
            },
            JianToolPanel.Tool("toolbox", context.getString(R.string.jian_browser_toolbox), R.drawable.jian_chrome_toolbox,
                enabled = webpage) { showToolbox() },
            JianToolPanel.Tool("spaces", context.getString(R.string.jian_spaces), R.drawable.jian_chrome_spaces,
                enabled = activity != null && sessionId == null && !privateMode) { activity?.showBrowseSpaces() },
            JianToolPanel.Tool("private", context.getString(R.string.jian_tabs_private_mode), R.drawable.jian_chrome_private,
                enabled = activity != null && sessionId == null, selected = privateMode, toggle = true) {
                activity?.toggleJianPrivateMode()
            },
            JianToolPanel.Tool("offline-library", context.getString(R.string.jian_offline_library),
                R.drawable.jian_chrome_archive, enabled = !privateMode, page = 1) {
                if (!privateMode) context.startActivity(Intent(context, OfflineLibraryActivity::class.java))
            },
            JianToolPanel.Tool("scripts", context.getString(R.string.jian_scripts), R.drawable.jian_chrome_script,
                enabled = !privateMode,
                longAction = { JianScriptTools.open(context, JianAddon.Scripts) },
                longActionLabel = R.string.jian_scripts_settings, page = 1) {
                val selected = currentSession
                val extension = store.state.extensions[JianAddon.Scripts.id]?.takeIf { it.enabled }
                val action = extension?.browserAction?.copyWithOverride(selected?.extensionState?.get(extension.id)?.browserAction)
                if (!isHomePage && selected != null && action != null && action.enabled != false) action.onClick()
                else JianScriptTools.open(context, JianAddon.Scripts)
            },
            JianToolPanel.Tool("font", context.getString(R.string.jian_web_text_size), R.drawable.jian_chrome_font, page = 1) {
                SettingsActivity.open(context, SettingsActivity.Section.TextSize)
            },
            JianToolPanel.Tool("full-screen", context.getString(R.string.jian_fullscreen), R.drawable.jian_chrome_fullscreen,
                enabled = webpage && activity != null && sessionId == null, page = 1) {
                activity?.enterJianFullscreen()
            },
            JianToolPanel.Tool("rotate", context.getString(R.string.jian_rotate_screen), R.drawable.jian_chrome_rotate,
                enabled = activity != null && sessionId == null, page = 1) { activity?.rotateJianScreen() },
            JianToolPanel.Tool("clean", context.getString(R.string.jian_cleanup), R.drawable.jian_chrome_clean, page = 1) {
                SettingsActivity.open(context, SettingsActivity.Section.Cleanup)
            },
        )
    }

    private fun webpageTools(
        tab: TabSessionState,
        canOpenInApp: Boolean,
        supportsPinning: Boolean,
        savedCopy: OfflineCopyLink?,
        scrollController: PanZoomController?,
    ): List<JianToolPanel.Tool> = buildList {
        val loading = tab.content.loading
        add(item("reload", if (loading) R.string.jian_browser_stop else R.string.jian_browser_reload,
            if (loading) R.drawable.jian_chrome_stop else R.drawable.jian_chrome_reload,
            if (loading) ToolbarMenu.Item.Stop else ToolbarMenu.Item.Reload(false)))
        if (!loading && !tab.readerState.active && !tab.engineState.crashed) {
            add(item("reload-bypass-cache", R.string.jian_browser_reload_bypass_cache, R.drawable.jian_chrome_reload,
                ToolbarMenu.Item.Reload(bypassCache = true)))
        }
        add(item("site-information", R.string.jian_site_information, R.drawable.ic_baseline_info,
            ToolbarMenu.Item.SiteInformation))
        if (!privateMode && store.state.extensions[JianAddon.BlockAds.id]?.enabled == true) {
            add(JianToolPanel.Tool("site-ads", context.getString(R.string.jian_site_ads),
                R.drawable.jian_chrome_shield) { openAdPanel() })
        }
        if (video != null && MediaSniffer.canOpen(tab)) {
            add(JianToolPanel.Tool("web-video", context.getString(R.string.jian_browser_sniffer),
                Icons.drawable.mozac_ic_play_fill_24, selected = context.components.mediaSniffer.enabled.value, toggle = true) { video.toggle() })
        }
        if (!privateMode && !tab.readerState.active && canBookmark(tab.content.url)) {
            add(JianToolPanel.Tool("save-bookmark", context.getString(R.string.jian_browser_save_bookmark),
                R.drawable.jian_chrome_bookmark_add, enabled = !tab.content.loading) { saveBookmark(tab.id, tab.content.url) })
            add(JianToolPanel.Tool("quick-access", context.getString(R.string.jian_browser_quick_access),
                R.drawable.jian_chrome_add, enabled = !tab.content.loading) { saveQuickAccess(tab.id, tab.content.url) })
        }
        add(item("find", R.string.jian_browser_find, R.drawable.jian_chrome_search, ToolbarMenu.Item.FindInPage))
        if (scrollController != null) {
            add(JianToolPanel.Tool("page-top", context.getString(R.string.jian_browser_page_top),
                R.drawable.ic_baseline_chevron_up) { scrollPage(scrollController, ScreenLength.top()) })
            add(JianToolPanel.Tool("page-bottom", context.getString(R.string.jian_browser_page_bottom),
                R.drawable.ic_baseline_chevron_down) { scrollPage(scrollController, ScreenLength.bottom()) })
        }
        add(item("share", R.string.jian_browser_share, R.drawable.jian_chrome_share, ToolbarMenu.Item.Share))
        JianCleanLink.withoutTracking(tab.content.url)?.let { cleanUrl ->
            add(JianToolPanel.Tool("copy-clean-link", context.getString(R.string.jian_browser_copy_clean_link),
                R.drawable.ic_baseline_link) { context.copyCleanLink(cleanUrl, tab.content.private) })
        }
        if (tab.readerState.readerable || tab.readerState.active) {
            add(item("reader", if (tab.readerState.active) R.string.jian_browser_exit_reader else R.string.jian_browser_reader,
                R.drawable.jian_chrome_reader, ToolbarMenu.Item.ReaderMode(tab.id)))
        }
        if (!privateMode && savedCopy != null && tab.offlineCopySource() == savedCopy.url) {
            add(JianToolPanel.Tool("read-offline-copy", context.getString(R.string.jian_offline_read_copy),
                R.drawable.jian_chrome_archive) { openOfflineCopy(tab, savedCopy) })
        }
        if (!privateMode && OfflineCapture.canSave(tab)) {
            add(item("save-offline", R.string.jian_offline_save, R.drawable.jian_chrome_save,
                ToolbarMenu.Item.SaveOffline(tab.id, tab.content.url)))
        }
        if (supportsPinning && JianWebsiteShortcut.canAdd(tab)) {
            add(item("home", R.string.jian_browser_homescreen, R.drawable.jian_chrome_home_add,
                ToolbarMenu.Item.AddToHomeScreen(tab.id, tab.content.url)))
            if (JianWebAppUrl.installable(tab) != null) {
                add(item("install-website", R.string.jian_pwa_install, R.drawable.jian_chrome_install,
                    ToolbarMenu.Item.InstallWebsite(tab.id, tab.content.url)))
            }
        }
        add(item("pdf", R.string.jian_browser_pdf, R.drawable.ic_baseline_pdf, ToolbarMenu.Item.PDF))
        add(item("print", R.string.jian_browser_print, R.drawable.jian_chrome_print, ToolbarMenu.Item.Print))
        if (canOpenInApp) {
            add(item("external", R.string.jian_browser_external, R.drawable.jian_chrome_external,
                ToolbarMenu.Item.OpenInApp))
        }
    }

    private fun attachedPageController(): PanZoomController? {
        val engine = pageEngineView as? GeckoEngineView ?: return null
        val view = engine.children.filterIsInstance<GeckoView>().singleOrNull() ?: return null
        return view.session?.takeIf { view.isAttachedToWindow && it.isOpen }?.panZoomController
    }

    private fun scrollPage(controller: PanZoomController, position: ScreenLength) {
        val behavior = if (ValueAnimator.areAnimatorsEnabled()) PanZoomController.SCROLL_BEHAVIOR_SMOOTH
            else PanZoomController.SCROLL_BEHAVIOR_AUTO
        controller.scrollTo(ScreenLength.zero(), position, behavior)
    }

    private fun showToolbox() {
        val tab = currentSession as? TabSessionState ?: return
        if (isHomePage || !JianPageTranslation.isWebPage(tab.content.url)) return
        toolbox?.dialog?.dismiss()
        val openedEngine = tab.engineState.engineSession
        val openedController = attachedPageController()
        var externalAppAvailable = canOpenInApp(tab.content.url)
        val supportsPinning = !tab.content.private && context.components.webAppUseCases.isPinningSupported()
        var savedCopy: OfflineCopyLink? = null
        fun livePage(): TabSessionState? = (currentSession as? TabSessionState)?.takeIf {
            it.id == tab.id && it.content.url == tab.content.url && it.content.private == tab.content.private
        }
        fun scrollController(page: TabSessionState): PanZoomController? = openedController?.takeIf {
            openedEngine != null && page.engineState.engineSession === openedEngine && !page.engineState.crashed &&
                !page.content.loading && !page.readerState.active && attachedPageController() === it
        }
        fun buildRows(page: TabSessionState): List<JianToolPanel.Tool> {
            val bottomActions = listOf("save-bookmark", "find", "web-video", "share", "reload")
            return webpageTools(page, externalAppAvailable, supportsPinning, savedCopy, scrollController(page))
                .filter { it.enabled }
                .sortedBy { bottomActions.indexOf(it.key).takeIf { index -> index >= 0 }?.plus(1) ?: 0 }
        }
        var rows = buildRows(tab)
        val toolboxAdapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tool = getItem(position)
                val rowContext = parent.context
                val groupInk = rowContext.getColor(toolboxTone(tool.key).ink)
                val label = convertView as? TextView ?: TextView(rowContext).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    letterSpacing = 0f
                    setPaddingRelative(JianChromeStyle.dp(rowContext, 16), JianChromeStyle.dp(rowContext, 6),
                        JianChromeStyle.dp(rowContext, 16), JianChromeStyle.dp(rowContext, 6))
                    textSize = 15f
                    minHeight = JianChromeStyle.dp(rowContext, 48)
                    compoundDrawablePadding = JianChromeStyle.dp(rowContext, 8)
                }
                label.tag = getItem(position)
                label.text = tool.label
                label.setTextColor(rowContext.getColor(R.color.jian_browser_ink))
                val size = JianChromeStyle.dp(rowContext, 24)
                val icon = rowContext.getDrawable(tool.icon)?.mutate()?.apply {
                    setTint(groupInk)
                    setBounds(0, 0, size, size)
                }
                label.setCompoundDrawablesRelative(icon, null, null, null)
                return label
            }
        }
        val builder = MaterialAlertDialogBuilder(context)
        val verticalInset = JianChromeStyle.dp(context, 8)
        val dialog = builder.setBackgroundInsetTop(verticalInset).setBackgroundInsetBottom(verticalInset).create()
        val content = object : LinearLayout(builder.context) {
            var heightLimit = Int.MAX_VALUE
                set(value) {
                    if (field == value) return
                    field = value
                    requestLayout()
                }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (heightLimit == Int.MAX_VALUE) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    return
                }
                val heightMode = MeasureSpec.getMode(heightMeasureSpec)
                val height = if (heightMode == MeasureSpec.UNSPECIFIED) heightLimit
                    else minOf(heightLimit, MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            ViewCompat.setAccessibilityPaneTitle(this, context.getString(R.string.jian_browser_toolbox))
        }
        val list = ListView(builder.context).apply {
            adapter = toolboxAdapter
            divider = null
            isVerticalScrollBarEnabled = true
            isStackFromBottom = true
        }
        content.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.setView(content)
        if (tab.content.private) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        var touching = false
        var scrolling = false

        fun refresh() {
            if (!dialog.isShowing) return
            val page = livePage()
            if (page == null) {
                dialog.dismiss()
                return
            }
            if (touching || scrolling) return
            val next = buildRows(page)
            if (rows.size == next.size && rows.indices.all {
                rows[it].key == next[it].key && rows[it].label == next[it].label && rows[it].icon == next[it].icon
            }) return
            val firstPosition = list.firstVisiblePosition
            val selectedPosition = list.selectedItemPosition
            val top = list.getChildAt(0)?.top
            val firstKey = rows.getOrNull(firstPosition)?.key
            val selectedKey = rows.getOrNull(selectedPosition)?.key
            rows = next
            toolboxAdapter.notifyDataSetChanged()
            val nextSelection = next.indexOfFirst { it.key == selectedKey }
            val nextFirst = next.indexOfFirst { it.key == firstKey }
            if (!list.isInTouchMode && nextSelection >= 0) {
                list.setSelection(nextSelection)
            } else if (nextFirst >= 0 && top != null) {
                list.setSelectionFromTop(nextFirst, top - list.paddingTop)
            }
        }

        val finishTouch = Runnable { touching = false; refresh() }
        val viewport = toolbar.rootView
        val visibleFrame = Rect()
        fun updateToolboxSize() {
            viewport.getWindowVisibleDisplayFrame(visibleFrame)
            val width = minOf((visibleFrame.width().takeIf { it > 0 } ?: viewport.width) - JianChromeStyle.dp(context, 16),
                JianChromeStyle.dp(context, 224))
            val height = minOf(visibleFrame.height().takeIf { it > 0 } ?: viewport.height, viewport.height)
            if (height > 0) {
                val cap = maxOf((height * 0.62f).roundToInt(), JianChromeStyle.dp(context, 160)).coerceAtMost(height)
                content.heightLimit = (cap - 2 * verticalInset).coerceAtLeast(1)
            }
            val window = dialog.window ?: return
            val attributes = window.attributes
            val gravity = Gravity.END or Gravity.BOTTOM
            val sideInset = JianChromeStyle.dp(context, 8)
            val bottomInset = context.resources.getDimensionPixelSize(R.dimen.browser_toolbar_height)
            if (attributes.gravity != gravity || attributes.x != sideInset || attributes.y != bottomInset) {
                window.attributes = attributes.apply {
                    this.gravity = gravity
                    x = sideInset
                    y = bottomInset
                }
            }
            if (width > 0 && window.attributes.width != width) {
                window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            }
        }
        val viewportListener = ViewTreeObserver.OnGlobalLayoutListener { updateToolboxSize() }
        toolbox = OpenToolbox(dialog, ::refresh)
        var copyLookup: Job? = null
        dialog.setOnDismissListener {
            copyLookup?.cancel()
            viewport.viewTreeObserver.removeOnGlobalLayoutListener(viewportListener)
            list.removeCallbacks(finishTouch)
            if (toolbox?.dialog === dialog) toolbox = null
        }
        dialog.window?.setGravity(Gravity.END or Gravity.BOTTOM)
        updateToolboxSize()
        list.apply {
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.removeCallbacks(finishTouch)
                        touching = true
                    }
                    MotionEvent.ACTION_UP -> view.postOnAnimationDelayed(
                        finishTouch, ViewConfiguration.getPressedStateDuration().toLong(),
                    )
                    MotionEvent.ACTION_CANCEL -> view.post(finishTouch)
                }
                false
            }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) {
                    scrolling = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                    if (!scrolling) view.post { refresh() }
                }

                override fun onScroll(view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) = Unit
            })
            setOnItemClickListener { _, view, _, _ ->
                val shown = view.tag as? JianToolPanel.Tool ?: return@setOnItemClickListener
                val current = livePage()
                if (current == null) {
                    dialog.dismiss()
                    return@setOnItemClickListener
                }
                if (shown.key == "external") externalAppAvailable = canOpenInApp(current.content.url)
                val action = webpageTools(current, externalAppAvailable, supportsPinning, savedCopy, scrollController(current))
                    .firstOrNull { it.key == shown.key && it.label == shown.label && it.enabled }
                if (action != null) {
                    dialog.dismiss()
                    action.action()
                } else {
                    touching = false
                    refresh()
                    Toast.makeText(context, R.string.jian_toolbox_action_changed, Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
        viewport.viewTreeObserver.addOnGlobalLayoutListener(viewportListener)
        updateToolboxSize()
        if (!privateMode) tab.offlineCopySource()?.let { url ->
            copyLookup = scope?.launch {
                val id = findOfflineCopy(url) ?: return@launch
                if (livePage()?.offlineCopySource() == url) {
                    savedCopy = OfflineCopyLink(url, id)
                    refresh()
                }
            }
        }
    }

    private data class OfflineCopyLink(val url: String, val id: Long)

    private suspend fun findOfflineCopy(url: String): Long? = try {
        context.components.offlineLibrary.findIdByUrl(url)
    } catch (error: CancellationException) {
        throw error
    } catch (_: android.database.sqlite.SQLiteException) {
        null
    }

    private fun openOfflineCopy(page: TabSessionState, copy: OfflineCopyLink) {
        scope?.launch {
            val id = findOfflineCopy(copy.url)
            val live = currentSession as? TabSessionState ?: return@launch
            if (privateMode || live.id != page.id || live.offlineCopySource() != copy.url ||
                live.content.loadRequest != page.content.loadRequest ||
                live.engineState.engineSession !== page.engineState.engineSession) return@launch
            if (id != null && id == copy.id) context.startActivity(OfflineLibraryActivity.readIntent(context, id))
            else Toast.makeText(context, R.string.jian_offline_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun canOpenInApp(url: String) = context.components.appLinksUseCases.appLinkRedirect(url).hasExternalApp()

    private fun toolboxTone(key: String) = when (key) {
        "web-video" -> JianChromeStyle.Tone.Reading
        "save-bookmark", "quick-access", "save-offline", "pdf" -> JianChromeStyle.Tone.Library
        "share", "copy-clean-link", "home", "install-website", "external", "print" -> JianChromeStyle.Tone.System
        else -> JianChromeStyle.Tone.Reading
    }

    private data class OpenToolbox(val dialog: AlertDialog, val refresh: () -> Unit)

    private var changingAds = false

    private fun toggleAdBlocking() {
        if (changingAds || privateMode || isHomePage) return
        scope?.launch {
            changingAds = true
            fun finishChange(message: Int) {
                changingAds = false
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
            try {
                val manager = context.components.addonManager
                val addon = manager.getAddonByID(JianAddon.BlockAds.id)
                if (addon == null) {
                    changingAds = false
                    JianScriptTools.open(context, JianAddon.BlockAds)
                } else if (addon.isEnabled()) {
                    manager.disableAddon(addon, onSuccess = { finishChange(R.string.jian_ads_disabled) },
                        onError = { finishChange(R.string.jian_addon_error) })
                } else {
                    manager.enableAddon(addon, onSuccess = { finishChange(R.string.jian_ads_enabled) },
                        onError = { finishChange(R.string.jian_addon_error) })
                }
            } catch (cancelled: CancellationException) {
                changingAds = false
                throw cancelled
            } catch (_: mozilla.components.feature.addons.AddonManagerException) {
                finishChange(R.string.jian_addon_error)
            }
        }
    }

    private fun openAdPanel() {
        val tab = currentSession as? TabSessionState ?: return
        if (isHomePage || tab.content.private || tab.readerState.active || !canBookmark(tab.content.url)) return
        val extension = store.state.extensions[JianAddon.BlockAds.id]?.takeIf { it.enabled }
        if (extension == null) {
            JianScriptTools.open(context, JianAddon.BlockAds)
            return
        }
        val action = extension.browserAction?.copyWithOverride(tab.extensionState[extension.id]?.browserAction)
        if (action == null || action.enabled == false) {
            Snackbar.make(toolbar, R.string.jian_mark_ad_unavailable, Snackbar.LENGTH_SHORT).show()
            return
        }
        action.onClick()
    }

    private fun saveQuickAccess(tabId: String, url: String) {
        val tab = currentSession as? TabSessionState ?: return
        if (tab.id != tabId || tab.content.url != url || privateMode || tab.content.loading ||
            tab.readerState.active || !canBookmark(url)) return
        val title = tab.content.title.takeIf { it.isNotBlank() } ?: Uri.parse(url).host ?: url
        scope?.launch {
            val message = try {
                val added = withContext(Dispatchers.IO) {
                    ShortcutDatabase.get(context).shortcutDao().insertIfAbsent(ShortcutEntity(url = url, title = title))
                }
                if (added) R.string.jian_browser_quick_access_saved else R.string.jian_browser_quick_access_exists
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: android.database.SQLException) {
                R.string.jian_browser_quick_access_failed
            }
            if (toolbar.isAttachedToWindow) Snackbar.make(toolbar, message, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun canBookmark(url: String): Boolean = Uri.parse(url).let { uri ->
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank() && uri.userInfo == null
    }

    private fun saveBookmark(tabId: String, url: String) {
        val tab = currentSession as? TabSessionState ?: return
        if (tab.id != tabId || tab.content.url != url || tab.content.private || tab.content.loading ||
            tab.readerState.active || !canBookmark(url)) return
        val manager = BookmarkManager.getInstance(context)
        val existing = manager.siteFor(url)
        if (existing != null) AddBookmarkSiteDialog(context, manager, existing).show()
        else AddBookmarkSiteDialog(context, tab.content.title.ifBlank { url }, url).show()
    }

    private fun showNavigationHistory(forward: Boolean) {
        historyLookup?.cancel()
        historyLookup = scope?.launch {
            if (!navigationHistory.show(forward)) {
                Snackbar.make(toolbar, R.string.jian_tab_history_unavailable, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun actionFeedback(context: Context): InsetDrawable = InsetDrawable(
        JianChromeStyle.background(context, radius = 14), JianChromeStyle.dp(context, 4),
    )

    private inner class NavigationAction(private val icon: Int, private val label: () -> Int,
        private val enabled: () -> Boolean,
        private val canHold: () -> Boolean = enabled,
        private val holdLabel: Int? = null,
        private val hold: (() -> Unit)? = null,
        private val click: () -> Unit) : Toolbar.Action {
        override fun createView(parent: ViewGroup): View = JianChromeStyle.icon(parent.context, icon,
            parent.context.getString(label()), iconSize = ACTION_ICON_SIZE) { if (enabled()) click() }.also { view ->
                view.background = actionFeedback(view.context)
                hold?.let { onHold ->
                    view.setOnLongClickListener {
                        if (!enabled() || !canHold()) return@setOnLongClickListener false
                        onHold()
                        true
                    }
                    view.isLongClickable = false
                }
                bind(view)
            }
        override fun bind(view: View) {
            val value = enabled()
            if (view.isEnabled != value) view.isEnabled = value
            val description = view.context.getString(label())
            if (view.contentDescription != description) {
                view.contentDescription = description
                view.tooltipText = description
            }
            val longClickable = value && hold != null && canHold()
            if (view.isLongClickable != longClickable) {
                view.isLongClickable = longClickable
                val action = AccessibilityActionCompat.ACTION_LONG_CLICK
                if (longClickable && holdLabel != null) {
                    ViewCompat.replaceAccessibilityAction(view, action, view.context.getString(holdLabel)) { host, _ ->
                        host.performLongClick()
                    }
                } else {
                    ViewCompat.removeAccessibilityAction(view, action.id)
                }
            }
        }
    }

    private companion object {
        const val ACTION_ICON_SIZE = 28
    }
}
