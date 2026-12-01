// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.InsetDrawable
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.updatePaddingRelative
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelProvider
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.addons.JianAddon
import com.cookiejarapps.android.smartcookieweb.addons.JianScriptTools
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager.SavePageResult
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutDatabase
import com.cookiejarapps.android.smartcookieweb.browser.shortcuts.ShortcutEntity
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity
import com.cookiejarapps.android.smartcookieweb.offline.OfflineCapture
import com.cookiejarapps.android.smartcookieweb.offline.OfflineLibraryActivity
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.media.MediaSniffer
import com.cookiejarapps.android.smartcookieweb.media.MediaSnifferDialog
import com.cookiejarapps.android.smartcookieweb.media.WebPlaybackDialog
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.findCustomTabOrSelectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.toolbar.BrowserToolbar
import mozilla.components.browser.toolbar.display.DisplayToolbar
import mozilla.components.concept.toolbar.Toolbar
import mozilla.components.feature.tabs.toolbar.TabCounterToolbarButton
import mozilla.components.lib.state.ext.flowScoped
import mozilla.components.support.base.feature.LifecycleAwareFeature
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
    private val isHomePage: Boolean = false
) : LifecycleAwareFeature, DefaultLifecycleObserver {
    private var scope: CoroutineScope? = null
    private var toolbox: androidx.appcompat.app.AlertDialog? = null
    private var mediaResults: androidx.appcompat.app.AlertDialog? = null
    private var webPlayback: androidx.appcompat.app.AlertDialog? = null
    private var historyLookup: Job? = null
    private val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<BrowserActivity>().firstOrNull()
    private val panel = JianToolPanel(context,
        onSettings = { interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Settings) },
        onExit = {
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()?.finishAndRemoveTask()
        })
    private val currentSession get() = store.state.findCustomTabOrSelectedTab(sessionId)
    private val navigationHistory = JianTabNavigationHistory(context) { currentSession }
    private val translationMemory = activity?.let { ViewModelProvider(it)[JianTranslationMemory::class.java] }
        ?: JianTranslationMemory()
    private val translation = JianPageTranslation(toolbar, store, { context.components.engine }, translationMemory) { currentSession }
    private val back = NavigationAction(R.drawable.jian_chrome_back,
        R.string.jian_browser_back, { currentSession?.content?.canGoBack == true },
        hold = { showNavigationHistory(forward = false) }) {
        interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Back(false))
    }
    private val forward = NavigationAction(R.drawable.jian_chrome_forward,
        R.string.jian_browser_forward, { currentSession?.content?.canGoForward == true },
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
            background = JianChromeStyle.background(context)
            minimumWidth = JianChromeStyle.dp(context, 48)
            minimumHeight = JianChromeStyle.dp(context, 48)
            stateListAnimator = null
            elevation = 0f
            val ink = context.getColor(R.color.jian_browser_ink)
            findViewById<ImageView>(TabCounterResources.id.counter_box)?.apply {
                setImageDrawable(null)
                setBackgroundResource(R.drawable.jian_chrome_tabs)
                backgroundTintList = ColorStateList.valueOf(ink)
                layoutParams = layoutParams.apply {
                    width = JianChromeStyle.dp(context, 26)
                    height = width
                }
            }
            findViewById<TextView>(TabCounterResources.id.counter_text)?.apply {
                setTextColor(ink)
                translationX = -1.35f * resources.displayMetrics.density
                translationY = 1.35f * resources.displayMetrics.density
            }
        }
    }
    private val menu = NavigationAction(R.drawable.jian_chrome_menu,
        R.string.jian_browser_tools, { true }) { panel.showTools(tools(store.state)) }

    init {
        toolbar.display.menuBuilder = null
        toolbar.display.menuController = null
        toolbar.addNavigationAction(back)
        toolbar.addNavigationAction(forward)
        toolbar.addBrowserAction(tabs)
        toolbar.addBrowserAction(menu)
        toolbar.elevation = 0f
        toolbar.setBackgroundColor(JianChromeStyle.color(context, R.color.jian_browser_surface))
        val urlInset = JianChromeStyle.dp(context, 6)
        toolbar.display.setUrlBackground(InsetDrawable(JianChromeStyle.shape(context,
            JianChromeStyle.color(context, R.color.jian_browser_address), 26), urlInset, 0, urlInset, 0))
        toolbar.findViewById<View>(mozilla.components.browser.toolbar.R.id.mozac_browser_toolbar_origin_view)?.apply {
            updatePaddingRelative(end = maxOf(paddingEnd, urlInset * 2))
        }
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
        toolbar.findViewById<View>(mozilla.components.browser.toolbar.R.id.mozac_browser_toolbar_site_info_indicator)?.apply {
            layoutParams = layoutParams.apply {
                width = JianChromeStyle.dp(context, 48)
                height = JianChromeStyle.dp(context, 48)
            }
        }
        owner.lifecycle.addObserver(this)
    }

    override fun start() {
        if (scope != null) return
        scope = store.flowScoped(dispatcher = Dispatchers.Main) { flow ->
            flow.map { state ->
                val tab = state.findCustomTabOrSelectedTab(sessionId)
                listOf(tab?.id, tab?.content?.canGoBack, tab?.content?.canGoForward,
                    tab?.content?.loading, tab?.content?.url, tab?.content?.private,
                    (tab as? TabSessionState)?.readerState,
                    tab?.translationsState, tab?.translationsState?.translationEngineState?.let(System::identityHashCode),
                    tab?.engineState?.engineSession, tab?.engineState?.crashed,
                    tab?.content?.history, tab?.content?.loadRequest,
                    tab?.extensionState, state.extensions, tab?.content?.webAppManifest, tab?.content?.securityInfo)
            }.distinctUntilChanged().collect {
                if (!isHomePage && translationMemory.enabled && !translation.isAutoEnabled) scope?.let(translation::open)
                translation.onSessionChanged(currentSession)
                navigationHistory.invalidate()
                toolbar.invalidateActions()
                if (panel.isShowing) panel.updateTools(tools(store.state))
            }
        }
        if (!isHomePage && translationMemory.enabled) scope?.let(translation::open)
        toolbar.invalidateActions()
    }

    override fun stop() {
        scope?.cancel()
        scope = null
        dismissMenu()
        translation.detach()
    }

    fun dismissMenu() {
        panel.dismiss()
        historyLookup?.cancel()
        historyLookup = null
        navigationHistory.dismiss()
        toolbox?.dismiss()
        toolbox = null
        mediaResults?.dismiss()
        mediaResults = null
        webPlayback?.dismiss()
        webPlayback = null
    }

    override fun onStart(owner: LifecycleOwner) = start()

    override fun onStop(owner: LifecycleOwner) = stop()

    override fun onDestroy(owner: LifecycleOwner) {
        stop()
        toolbar.removeNavigationAction(back)
        toolbar.removeNavigationAction(forward)
        toolbar.removeBrowserAction(tabs)
        toolbar.removeBrowserAction(menu)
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
        val translated = tab?.translationsState?.isTranslated == true || translation.isAutoEnabled
        val loading = webpage && tab?.content?.loading == true
        return listOf(
            item("bookmarks", R.string.jian_browser_bookmarks, R.drawable.jian_chrome_bookmark, ToolbarMenu.Item.Bookmarks),
            item("history", R.string.jian_browser_history, R.drawable.jian_chrome_history, ToolbarMenu.Item.History),
            JianToolPanel.Tool("downloads", context.getString(R.string.jian_browser_downloads), R.drawable.jian_chrome_download) {
                JianDownloadsActivity.open(context, privateMode)
            },
            item("reload", if (loading) R.string.jian_browser_stop else R.string.jian_browser_reload,
                if (loading) R.drawable.jian_chrome_stop else R.drawable.jian_chrome_reload,
                if (loading) ToolbarMenu.Item.Stop else ToolbarMenu.Item.Reload(false)).copy(enabled = webpage),
            JianToolPanel.Tool("offline-library", context.getString(R.string.jian_offline_library),
                R.drawable.jian_chrome_archive, enabled = !privateMode) {
                if (!privateMode) context.startActivity(Intent(context, OfflineLibraryActivity::class.java))
            },
            JianToolPanel.Tool("translate", context.getString(R.string.jian_browser_translate),
                if (translated) R.drawable.jian_chrome_translate_active else R.drawable.jian_chrome_translate,
                enabled = webpage && !loading && tab?.readerState?.active == false && tab.engineState.engineSession != null,
                selected = translated, longAction = { scope?.let(translation::chooseSettings) }) {
                scope?.let(translation::open)
            },
            JianToolPanel.Tool("block-ads", context.getString(R.string.jian_block_ads), R.drawable.jian_chrome_shield,
                enabled = webpage && !privateMode && tab?.readerState?.active == false,
                selected = !privateMode && state.extensions[JianAddon.BlockAds.id]?.enabled == true) { openAdPanel() },
            JianToolPanel.Tool("private", context.getString(R.string.jian_tabs_private_mode), R.drawable.jian_chrome_private,
                enabled = activity != null && sessionId == null, selected = privateMode, toggle = true) {
                activity?.toggleJianPrivateMode()
            },
            JianToolPanel.Tool("toolbox", context.getString(R.string.jian_browser_toolbox), R.drawable.jian_chrome_toolbox,
                enabled = webpage) { showToolbox() },
            JianToolPanel.Tool("full-screen", context.getString(R.string.jian_fullscreen), R.drawable.jian_chrome_fullscreen,
                enabled = webpage && activity != null && sessionId == null, page = 1) {
                activity?.enterJianFullscreen()
            },
            JianToolPanel.Tool("rotate", context.getString(R.string.jian_rotate_screen), R.drawable.jian_chrome_rotate,
                enabled = activity != null && sessionId == null, page = 1) { activity?.rotateJianScreen() },
            JianToolPanel.Tool("font", context.getString(R.string.jian_web_text_size), R.drawable.jian_chrome_font, page = 1) {
                SettingsActivity.open(context, SettingsActivity.Section.TextSize)
            },
            JianToolPanel.Tool("clean", context.getString(R.string.jian_cleanup), R.drawable.jian_chrome_clean, page = 1) {
                SettingsActivity.open(context, SettingsActivity.Section.Cleanup)
            },
            JianToolPanel.Tool("scripts", context.getString(R.string.jian_scripts), R.drawable.jian_chrome_script,
                enabled = !privateMode,
                longAction = { JianScriptTools.open(context, JianAddon.Scripts) }, page = 1) {
                val selected = currentSession
                val extension = store.state.extensions[JianAddon.Scripts.id]?.takeIf { it.enabled }
                val action = extension?.browserAction?.copyWithOverride(selected?.extensionState?.get(extension.id)?.browserAction)
                if (!isHomePage && selected != null && action != null && action.enabled != false) action.onClick()
                else JianScriptTools.open(context, JianAddon.Scripts)
            },
        )
    }

    private fun webpageTools(tab: TabSessionState): List<JianToolPanel.Tool> = buildList {
        if (MediaSniffer.canOpen(tab)) {
            add(JianToolPanel.Tool("web-playback", context.getString(R.string.jian_playback_title), Icons.drawable.mozac_ic_play_fill_24) {
                scope?.let { active ->
                    webPlayback?.dismiss()
                    webPlayback = WebPlaybackDialog.show(context, active, context.components.mediaSniffer, tab) {
                        currentSession as? TabSessionState
                    }
                }
            })
            add(JianToolPanel.Tool("media-sniffer", context.getString(R.string.jian_browser_sniffer), R.drawable.jian_chrome_sniffer) {
                scope?.let { active ->
                    mediaResults?.dismiss()
                    mediaResults = MediaSnifferDialog.show(context, active, context.components.mediaSniffer, tab) {
                        currentSession as? TabSessionState
                    }
                }
            })
        }
        if (!privateMode && !tab.readerState.active && canBookmark(tab.content.url)) {
            add(JianToolPanel.Tool("save-bookmark", context.getString(R.string.jian_browser_save_bookmark),
                R.drawable.jian_chrome_bookmark_add, enabled = !tab.content.loading) { saveBookmark(tab.id, tab.content.url) })
            add(JianToolPanel.Tool("quick-access", context.getString(R.string.jian_browser_quick_access),
                R.drawable.jian_chrome_add, enabled = !tab.content.loading) { saveQuickAccess(tab.id, tab.content.url) })
        }
        add(item("find", R.string.jian_browser_find, R.drawable.jian_chrome_search, ToolbarMenu.Item.FindInPage))
        add(item("share", R.string.jian_browser_share, R.drawable.jian_chrome_share, ToolbarMenu.Item.Share))
        if (tab.readerState.readerable || tab.readerState.active) {
            add(item("reader", if (tab.readerState.active) R.string.jian_browser_exit_reader else R.string.jian_browser_reader,
                R.drawable.jian_chrome_reader, ToolbarMenu.Item.ReaderMode(tab.id)))
        }
        if (!privateMode && OfflineCapture.canSave(tab)) {
            add(item("save-offline", R.string.jian_offline_save, R.drawable.jian_chrome_save,
                ToolbarMenu.Item.SaveOffline(tab.id, tab.content.url)))
        }
        if (JianWebsiteShortcut.canAdd(tab) && context.components.webAppUseCases.isPinningSupported()) {
            add(item("home", R.string.jian_browser_homescreen, R.drawable.jian_chrome_home_add,
                ToolbarMenu.Item.AddToHomeScreen(tab.id, tab.content.url)))
            if (JianWebAppUrl.installable(tab) != null) {
                add(item("install-website", R.string.jian_pwa_install, R.drawable.jian_chrome_install,
                    ToolbarMenu.Item.InstallWebsite(tab.id, tab.content.url)))
            }
        }
        add(item("pdf", R.string.jian_browser_pdf, R.drawable.jian_chrome_save, ToolbarMenu.Item.PDF))
        add(item("print", R.string.jian_browser_print, R.drawable.jian_chrome_print, ToolbarMenu.Item.Print))
        if (context.components.appLinksUseCases.appLinkRedirect(tab.content.url).hasExternalApp()) {
            add(item("external", R.string.jian_browser_external, R.drawable.jian_chrome_external,
                ToolbarMenu.Item.OpenInApp))
        }
    }

    private fun showToolbox() {
        val tab = currentSession as? TabSessionState ?: return
        if (isHomePage || !JianPageTranslation.isWebPage(tab.content.url)) return
        val actions = webpageTools(tab).filter { it.enabled }
        val adapter = object : android.widget.ArrayAdapter<JianToolPanel.Tool>(context,
            android.R.layout.simple_list_item_1, actions) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val label = super.getView(position, convertView, parent) as android.widget.TextView
                val action = actions[position]
                val icon = context.getDrawable(action.icon)?.mutate()?.apply {
                    setTint(context.getColor(R.color.jian_browser_reading_ink))
                }
                label.text = action.label
                label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
                label.compoundDrawablePadding = JianChromeStyle.dp(context, 14)
                return label
            }
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.jian_browser_toolbox).setAdapter(adapter) { _, index ->
            val current = currentSession as? TabSessionState ?: return@setAdapter
            if (current.id == tab.id && current.content.url == tab.content.url) {
                webpageTools(current).firstOrNull { it.key == actions[index].key && it.enabled }?.action?.invoke()
            }
        }.show()
        toolbox = dialog
        dialog.setOnDismissListener { if (toolbox === dialog) toolbox = null }
        dialog.window?.apply {
            val density = context.resources.displayMetrics.density
            val width = minOf(context.resources.displayMetrics.widthPixels - (24 * density).toInt(), (308 * density).toInt())
            setGravity(android.view.Gravity.END or android.view.Gravity.BOTTOM)
            setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
            attributes = attributes.apply {
                x = (8 * density).toInt()
                y = (52 * density).toInt()
            }
        }
    }

    private fun openAdPanel() {
        val tab = currentSession as? TabSessionState ?: return
        if (isHomePage || tab.content.private || tab.readerState.active || !canBookmark(tab.content.url)) return
        val extension = store.state.extensions[JianAddon.BlockAds.id]?.takeIf { it.enabled }
        if (extension == null) {
            Snackbar.make(toolbar, R.string.jian_mark_ad_not_ready, Snackbar.LENGTH_LONG)
                .setAction(R.string.jian_addon_options) { JianScriptTools.open(context, JianAddon.BlockAds) }.show()
            return
        }
        val action = extension.browserAction?.copyWithOverride(tab.extensionState[extension.id]?.browserAction)
        if (action == null || action.enabled == false) {
            Snackbar.make(toolbar, R.string.jian_mark_ad_unavailable, Snackbar.LENGTH_SHORT).show()
            return
        }
        action.onClick()
        android.widget.Toast.makeText(context, R.string.jian_mark_ad_picker, android.widget.Toast.LENGTH_SHORT).show()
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
        val preferences = UserPreferences(context)
        val result = BookmarkManager.getInstance(context).addCurrentPage(tab.content.title, url,
            if (preferences.bookmarkFolder) preferences.bookmarkFolderId else -1L)
        val message = when (result) {
            SavePageResult.SAVED -> R.string.jian_browser_bookmark_saved
            SavePageResult.ALREADY_SAVED -> R.string.jian_browser_bookmark_exists
            SavePageResult.FAILED -> R.string.jian_browser_bookmark_failed
        }
        val feedback = Snackbar.make(toolbar, message, if (result == SavePageResult.FAILED) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
        if (result == SavePageResult.SAVED) {
            feedback.setAction(R.string.jian_browser_bookmarks) {
                interactor.onBrowserToolbarMenuItemTapped(ToolbarMenu.Item.Bookmarks)
            }
        }
        feedback.show()
    }

    private fun showNavigationHistory(forward: Boolean) {
        historyLookup?.cancel()
        historyLookup = scope?.launch {
            if (!navigationHistory.show(forward)) {
                Snackbar.make(toolbar, R.string.jian_tab_history_unavailable, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private inner class NavigationAction(private val icon: Int, private val label: Int,
        private val enabled: () -> Boolean,
        private val hold: (() -> Unit)? = null,
        private val click: () -> Unit) : Toolbar.Action {
        override fun createView(parent: ViewGroup): View = JianChromeStyle.icon(parent.context, icon,
            parent.context.getString(label), iconSize = 26) { if (enabled()) click() }.also { view ->
                hold?.let { onHold -> view.setOnLongClickListener {
                    if (!enabled()) return@setOnLongClickListener false
                    onHold()
                    true
                } }
                bind(view)
            }
        override fun bind(view: View) {
            val value = enabled()
            if (view.isEnabled != value) view.isEnabled = value
        }
    }
}
