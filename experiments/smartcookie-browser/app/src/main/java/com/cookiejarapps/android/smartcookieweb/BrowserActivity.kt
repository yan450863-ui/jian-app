package com.cookiejarapps.android.smartcookieweb

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.AttributeSet
import android.view.View
import android.view.KeyEvent
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import com.google.android.material.snackbar.Snackbar
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.IdRes
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentManager
import androidx.navigation.NavDirections
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.NavigationUI
import com.cookiejarapps.android.smartcookieweb.addons.WebExtensionPopupFragment
import com.cookiejarapps.android.smartcookieweb.addons.WebExtensionTabletPopupFragment
import com.cookiejarapps.android.smartcookieweb.browser.*
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui.BookmarkFragment
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.browser.home.HomeFragmentDirections
import com.cookiejarapps.android.smartcookieweb.browser.spaces.bindSpaceTaskBar
import com.cookiejarapps.android.smartcookieweb.browser.tabs.TabsTrayFragment
import com.cookiejarapps.android.smartcookieweb.browser.tabs.tabAfterClosingSelection
import com.cookiejarapps.android.smartcookieweb.browser.tabs.canDuplicateTab
import com.cookiejarapps.android.smartcookieweb.browser.tabs.canReuseDuplicateHistory
import com.cookiejarapps.android.smartcookieweb.browser.tabs.duplicateSnapshot
import com.cookiejarapps.android.smartcookieweb.browser.tabs.matchesDuplicateSource
import com.cookiejarapps.android.smartcookieweb.databinding.ActivityMainBinding
import com.cookiejarapps.android.smartcookieweb.ext.alreadyOnDestination
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.ext.isAppInDarkTheme
import com.cookiejarapps.android.smartcookieweb.ext.nav
import com.cookiejarapps.android.smartcookieweb.history.HistoryActivity
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.search.SearchDialogFragmentDirections
import com.cookiejarapps.android.smartcookieweb.ecosystem.showTaskPreview
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.cookiejarapps.android.smartcookieweb.settings.ThemeChoice
import com.cookiejarapps.android.smartcookieweb.utils.Utils
import com.cookiejarapps.android.smartcookieweb.updates.BrowserAutoUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.icons.IconRequest
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.WebExtensionState
import mozilla.components.browser.state.state.recover.RecoverableTab
import mozilla.components.browser.state.state.selectedOrDefaultSearchEngine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView
import mozilla.components.feature.contextmenu.ext.DefaultSelectionActionDelegate
import mozilla.components.feature.media.service.AbstractMediaSessionService
import mozilla.components.feature.search.ext.createSearchEngine
import mozilla.components.feature.search.ext.buildSearchUrl
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.base.feature.ActivityResultHandler
import mozilla.components.support.base.feature.UserInteractionHandler
import mozilla.components.support.ktx.kotlin.isUrl
import mozilla.components.support.ktx.kotlin.toNormalizedUrl
import mozilla.components.support.locale.LocaleAwareAppCompatActivity
import mozilla.components.support.utils.SafeIntent
import mozilla.components.support.webextensions.WebExtensionPopupObserver


/**
 * Activity that holds the [BrowserFragment].
 */
open class BrowserActivity : LocaleAwareAppCompatActivity(), ComponentCallbacks2, NavHostActivity {

    lateinit var binding: ActivityMainBinding

    lateinit var browsingModeManager: BrowsingModeManager
    lateinit private var currentTheme: BrowsingMode
    private var jianTabChangeInProgress = false
    private var taskPreview: androidx.appcompat.app.AlertDialog? = null
    private var jianHomeReturn: HomeReturn? = null

    val isJianPrivateMode: Boolean
        get() = components.store.state.selectedTab?.content?.private ?: browsingModeManager.mode.isPrivate

    private val jianSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (!isJianPrivateMode) openJianPageResult(result)
    }
    private val jianHistory = registerForActivityResult(ActivityResultContracts.StartActivityForResult(), ::openJianPageResult)

    internal fun openJianSettings(privateMode: Boolean = isJianPrivateMode) {
        jianSettings.launch(SettingsActivity.mainIntent(this, privateMode))
    }

    internal fun openJianHistory() {
        jianHistory.launch(HistoryActivity.openIntent(this))
    }

    private fun openJianPageResult(result: ActivityResult) {
        if (result.resultCode != SettingsActivity.RESULT_OPEN_PAGE) return
        val data = result.data ?: return
        val url = data.getStringExtra(SettingsActivity.EXTRA_PAGE_URL)?.takeUnless { it.isBlank() } ?: return
        val newTab = data.getBooleanExtra(SettingsActivity.EXTRA_PAGE_NEW_TAB, false)
        val privateMode = if (newTab) data.getBooleanExtra(SettingsActivity.EXTRA_PAGE_PRIVATE, false) else isJianPrivateMode
        openJianPage(url, newTab, privateMode)
    }

    internal fun openJianBookmarks() {
        openNavigationSheet(::BookmarkFragment)
    }

    internal fun openJianPage(url: String, newTab: Boolean, privateMode: Boolean = isJianPrivateMode) {
        if (newTab || privateMode != isJianPrivateMode) {
            val tabId = components.tabsUseCases.addTab(url, selectTab = false, private = privateMode)
            showJianTab(tabId)
        } else {
            openToBrowserAndLoad(url, false, BrowserDirection.FromGlobal)
        }
    }

    internal fun openJianTabs(privateGroup: Boolean = isJianPrivateMode) {
        openNavigationSheet { TabsTrayFragment.create(privateGroup) }
    }

    internal fun closeJianTabs(closing: List<TabSessionState>): List<RecoverableTab> {
        if (jianTabChangeInProgress || isFinishing || supportFragmentManager.isStateSaved) return emptyList()
        val app = components
        val state = app.store.state
        val task = if (BuildConfig.JIAN_ECOSYSTEM) app.ecosystemPageRead.taskTab.value else null
        val ids = closing.map { it.id }
        val saved = app.recentlyClosed.remember(closing, task)
        val selected = state.selectedTab
        if (selected != null && selected.id in ids) {
            val nextId = tabAfterClosingSelection(state.tabs, selected, ids.toSet() + listOfNotNull(task))
                ?: app.tabsUseCases.addTab("about:homepage", selectTab = false, startLoading = false)
            showJianTab(nextId)
        }
        app.tabsUseCases.removeTabs(ids)
        return saved
    }

    internal fun closeWithUndo(tab: TabSessionState) {
        if (tab.content.private != isJianPrivateMode || tab.id == components.ecosystemPageRead.taskTab.value) return
        val saved = closeJianTabs(listOf(tab)).singleOrNull() ?: return
        if (components.store.state.findTab(tab.id) != null) return
        Snackbar.make(binding.root, R.string.jian_tabs_closed, Snackbar.LENGTH_LONG)
            .setAction(R.string.jian_tabs_undo_close) { reopenTab(saved) }.show()
    }

    private fun reopenTab(tab: RecoverableTab?) {
        if (isJianPrivateMode) return
        if (tab == null) {
            Snackbar.make(binding.root, R.string.jian_tabs_recent_empty, Snackbar.LENGTH_SHORT).show()
            return
        }
        restoreJianTab(tab) { opened ->
            if (!opened && !isFinishing) Snackbar.make(binding.root, R.string.jian_tabs_recent_restore_failed,
                Snackbar.LENGTH_SHORT).show()
        }
    }

    override fun dispatchKeyShortcutEvent(event: KeyEvent): Boolean {
        val shifted = event.hasModifiers(KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
        if (event.action != KeyEvent.ACTION_DOWN || (!shifted && !event.hasModifiers(KeyEvent.META_CTRL_ON)) ||
            isFinishing || isInPictureInPictureMode || supportFragmentManager.isStateSaved || !hasWindowFocus()
        ) return super.dispatchKeyShortcutEvent(event)
        val destination = navHost.navController.currentDestination?.id
        val page = navHost.childFragmentManager.primaryNavigationFragment as? BaseBrowserFragment
        val home = destination == R.id.homeFragment
        if (!home && (destination != R.id.browserFragment || page == null || page.customTabSessionId != null)) {
            return super.dispatchKeyShortcutEvent(event)
        }
        val state = components.store.state
        val tab = state.selectedTab ?: return super.dispatchKeyShortcutEvent(event)
        val key = event.keyCode
        if (shifted && key != KeyEvent.KEYCODE_TAB && key != KeyEvent.KEYCODE_T && key != KeyEvent.KEYCODE_N) {
            return super.dispatchKeyShortcutEvent(event)
        }
        if (event.repeatCount > 0 && key in listOf(KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_W)) return true
        if (!state.restoreComplete || jianTabChangeInProgress) return super.dispatchKeyShortcutEvent(event)
        when (key) {
            KeyEvent.KEYCODE_T -> if (shifted) reopenTab(components.recentlyClosed.snapshot().firstOrNull()) else openJianTab()
            KeyEvent.KEYCODE_N -> if (shifted) openJianTab(true) else return super.dispatchKeyShortcutEvent(event)
            KeyEvent.KEYCODE_W -> closeWithUndo(tab)
            KeyEvent.KEYCODE_H -> openJianHistory()
            KeyEvent.KEYCODE_TAB, in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                val task = components.ecosystemPageRead.taskTab.value
                val group = state.tabs.filter { it.content.private == tab.content.private && it.id != task }
                val index = group.indexOfFirst { it.id == tab.id }
                if (index < 0) return true
                val target = when (key) {
                    KeyEvent.KEYCODE_TAB -> Math.floorMod(index + if (shifted) -1 else 1, group.size)
                    KeyEvent.KEYCODE_9 -> group.lastIndex
                    else -> key - KeyEvent.KEYCODE_1
                }
                if (target != index) group.getOrNull(target)?.let { showJianTab(it.id) }
            }
            KeyEvent.KEYCODE_L -> if (home) navHost.navController.navigate(
                HomeFragmentDirections.actionGlobalSearchDialog(sessionId = null, pastedText = null)
            ) else return page?.handlePageShortcut(key) == true
            KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_R -> if (home || page?.handlePageShortcut(key) != true) {
                return super.dispatchKeyShortcutEvent(event)
            }
            else -> return super.dispatchKeyShortcutEvent(event)
        }
        return true
    }

    private fun openNavigationSheet(create: () -> BrowserBottomSheet) {
        val fragments = supportFragmentManager
        if (!isFinishing && !fragments.isStateSaved && fragments.findFragmentByTag(NAVIGATION_SHEET) == null) {
            create().showNow(fragments, NAVIGATION_SHEET)
        }
    }

    private var isToolbarInflated = false
    private lateinit var navigationToolbar: Toolbar

    private val navHost by lazy {
        supportFragmentManager.findFragmentById(R.id.container) as NavHostFragment
    }

    internal fun enterJianFullscreen() {
        (navHost.childFragmentManager.primaryNavigationFragment as? BaseBrowserFragment)?.enterJianFullscreen()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isInPictureInPictureMode && !isJianPrivateMode) {
            (navHost.childFragmentManager.primaryNavigationFragment as? BaseBrowserFragment)?.onHomePressed()
        }
    }

    internal fun rotateJianScreen() {
        requestedOrientation = if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private val externalSourceIntentProcessors by lazy {
        listOf(
                OpenBrowserIntentProcessor(this, ::getIntentSessionId),
                OpenSpecificTabIntentProcessor(this)
        )
    }

    private val webExtensionPopupFeature by lazy {
        WebExtensionPopupObserver(components.store, ::openPopup)
    }

    private var originalContext: Context? = null

    private var lastToolbarPosition: Int = 0

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        lastToolbarPosition = UserPreferences(this).toolbarPosition
    }

    protected open fun getIntentSessionId(intent: SafeIntent): String? = null

    @VisibleForTesting
    internal fun isActivityColdStarted(startingIntent: Intent, activityIcicle: Bundle?): Boolean {
        return activityIcicle == null && startingIntent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val oldPanels = supportFragmentManager.fragments.filterIsInstance<BrowserBottomSheet>().filter { it.id != 0 }
        if (oldPanels.isNotEmpty()) {
            supportFragmentManager.beginTransaction().apply {
                oldPanels.forEach { remove(it) }
            }.commitNow()
        }

        components.publicSuffixList.prefetch()

        // Private tabs live only in the current process. On recreation, follow the live selection.
        browsingModeManager = createBrowsingModeManager(
            BrowsingMode.fromBoolean(components.store.state.selectedTab?.content?.private == true)
        )
        currentTheme = browsingModeManager.mode
        updateWindowPrivacy(currentTheme)

        binding = ActivityMainBinding.inflate(layoutInflater)
        val view = binding.root

        setContentView(view)
        if (BuildConfig.JIAN_ECOSYSTEM) bindSpaceTaskBar(navHost.navController, ::showJianTab)

        if(UserPreferences(this).firstLaunch){
            UserPreferences(this).firstLaunch = false
        }

        lastToolbarPosition = UserPreferences(this).toolbarPosition

        if (isActivityColdStarted(intent, savedInstanceState) &&
            !externalSourceIntentProcessors.any { it.process(intent, navHost.navController, this.intent) }) {
            navigateToBrowserOnColdStart()
        }

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom,
            )
            val insetsController = WindowCompat.getInsetsController(window, v)
            insetsController.isAppearanceLightStatusBars = !isAppInDarkTheme()
            WindowInsetsCompat.CONSUMED
            WindowInsetsCompat.CONSUMED
        }

        components.appRequestInterceptor.setNavController(navHost.navController)

        lifecycle.addObserver(webExtensionPopupFeature)

        components.notificationsDelegate.bindToActivity(this)
    }

    override fun onResume() {
        super.onResume()
        val currentPosition = UserPreferences(this).toolbarPosition
        if (currentPosition != lastToolbarPosition) {
            lastToolbarPosition = currentPosition
            recreate()
            return
        }
        BrowserAutoUpdate.check(this) {
            !isJianPrivateMode && !isInPictureInPictureMode && taskPreview?.isShowing != true &&
                components.ecosystemPageRead.taskTab.value == null &&
                supportFragmentManager.fragments.none { it is androidx.fragment.app.DialogFragment && it.dialog?.isShowing == true }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) components.checkpointSessions()
    }

    final override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // TODO: temporary fix
        if (intent.action != AbstractMediaSessionService.ACTION_SWITCH_TAB) {
            openToBrowser(BrowserDirection.FromGlobal)
        }
        intent.let {
            handleNewIntent(it)
        }
    }

    open fun handleNewIntent(intent: Intent) {
        val intentProcessors = externalSourceIntentProcessors
        val intentHandled =
            intentProcessors.any { it.process(intent, navHost.navController, this.intent) }
        if (intent.action != AbstractMediaSessionService.ACTION_SWITCH_TAB || !intentHandled) {
            browsingModeManager.mode = BrowsingMode.Normal
        }

        if (intentHandled) {
            supportFragmentManager
                .primaryNavigationFragment
                ?.childFragmentManager
                ?.fragments
                ?.lastOrNull()
        }
    }

    open fun navigateToBrowserOnColdStart() {
        if (!browsingModeManager.mode.isPrivate) {
            openToBrowser(BrowserDirection.FromGlobal, null)
        }
    }

    // The same window hosts home and web content. A fragment leaving the screen must
    // never clear protection on the next private page, including across recreation.
    private fun updateWindowPrivacy(mode: BrowsingMode) {
        val secure = mode.isPrivate || components.store.state.selectedTab?.content?.private == true
        if (secure) window.addFlags(FLAG_SECURE) else window.clearFlags(FLAG_SECURE)
    }

    protected open fun createBrowsingModeManager(initialMode: BrowsingMode): BrowsingModeManager {
        return DefaultBrowsingModeManager(initialMode) { newMode ->
            updateWindowPrivacy(newMode)
            if (!jianTabChangeInProgress && newMode != currentTheme) {
                if(!isFinishing) recreate()
            }
        }
    }

    @MainThread
    fun toggleJianPrivateMode() {
        if (jianTabChangeInProgress) return
        val privateMode = !isJianPrivateMode
        val recent = components.store.state.tabs.asReversed().asSequence()
            .filter { it.content.private == privateMode }
            .maxWithOrNull(compareBy<TabSessionState> { maxOf(it.lastAccess, it.lastVisibleAt) }
                .thenBy { it.createdAt })
        if (recent != null) {
            showJianTab(recent.id)
        } else {
            openJianTabs(privateGroup = privateMode)
        }
    }

    @MainThread
    internal fun openJianTab(privateMode: Boolean = isJianPrivateMode) = changeJianTab {
        addJianTab(privateMode)
    }

    @MainThread
    internal fun openJianHome() {
        val address = UserPreferences(this).newTabUrl
        if (address != "about:homepage") {
            if (!jianTabChangeInProgress) components.sessionUseCases.loadUrl.invoke(address)
            return
        }
        openBuiltInHome()
    }

    private fun openBuiltInHome() = changeJianTab(rememberHomeSource = true) {
        val privateMode = isJianPrivateMode
        val state = components.store.state
        val home = state.tabs.lastOrNull {
            it.content.url == "about:homepage" && it.content.private == privateMode &&
                !it.content.canGoBack && !it.content.canGoForward
        }
        if (home != null) {
            components.tabsUseCases.selectTab(home.id)
            home.id
        } else {
            components.tabsUseCases.addTab("about:homepage", selectTab = true, startLoading = false, private = privateMode)
        }
    }

    internal fun showJianTab(tabId: String) {
        if (BuildConfig.JIAN_ECOSYSTEM && components.ecosystemPageRead.taskTab.value == tabId) {
            if (taskPreview?.isShowing != true) taskPreview = showTaskPreview(tabId) { showJianTab(tabId) }
            return
        }
        changeJianTab {
            components.tabsUseCases.selectTab(tabId)
            tabId
        }
    }

    @MainThread
    internal fun duplicateJianTab(source: TabSessionState, stillRequested: () -> Boolean, onOpened: (Boolean) -> Unit) {
        val app = components
        changeJianTab(onOpened = onOpened) {
            val snapshot = withContext(Dispatchers.Default) { source.duplicateSnapshot() }
            if (!stillRequested() || isFinishing || supportFragmentManager.isStateSaved) return@changeJianTab null
            val state = app.store.state
            val live = state.findTab(source.id) ?: return@changeJianTab null
            val task = if (BuildConfig.JIAN_ECOSYSTEM) app.ecosystemPageRead.taskTab.value else null
            if (!state.restoreComplete || !live.matchesDuplicateSource(source) || !live.canDuplicateTab(task)) {
                return@changeJianTab null
            }
            val currentSnapshot = snapshot?.takeIf {
                live.engineState.engineSessionState === it && live.canReuseDuplicateHistory() &&
                    live.content.canGoBack == source.content.canGoBack &&
                    live.content.canGoForward == source.content.canGoForward
            }
            app.tabsUseCases.duplicateTab(live.copy(engineState = live.engineState.copy(engineSessionState = currentSnapshot)))
        }
    }

    @MainThread
    internal fun restoreJianTab(tab: RecoverableTab, onOpened: (Boolean) -> Unit) {
        val app = components
        val id = tab.state.id
        if (tab.state.private || !app.recentlyClosed.contains(tab)) {
            onOpened(false)
            return
        }
        changeJianTab(onOpened = { opened ->
            if (opened) app.recentlyClosed.remove(tab)
            onOpened(opened)
        }) {
            val recovery = withContext(Dispatchers.Default) { tab.withCurrentPageSnapshot() }
            val state = app.store.state
            if (!app.recentlyClosed.contains(tab) || !state.restoreComplete ||
                isFinishing || supportFragmentManager.isStateSaved
            ) {
                return@changeJianTab null
            }
            if (state.tabs.none { it.id == id }) app.tabsUseCases.restore(listOf(recovery))
            app.tabsUseCases.selectTab(id)
            id
        }
    }

    private fun addJianTab(privateMode: Boolean): String {
        val url = UserPreferences(this).newTabUrl.takeUnless { it == "about:blank" } ?: "about:homepage"
        return components.tabsUseCases.addTab(
            url,
            selectTab = true,
            startLoading = url != "about:homepage",
            private = privateMode,
        )
    }

    private fun changeJianTab(
        rememberHomeSource: Boolean = false,
        focusOnAddressBar: Boolean = false,
        onOpened: ((Boolean) -> Unit)? = null,
        requestTab: suspend () -> String?,
    ) {
        if (jianTabChangeInProgress || isFinishing || supportFragmentManager.isStateSaved) {
            onOpened?.invoke(false)
            return
        }
        jianTabChangeInProgress = true
        lifecycleScope.launch {
            val store = components.store
            val navigation = navHost.navController
            val homeSource = if (rememberHomeSource && navigation.currentDestination?.id == R.id.browserFragment) {
                store.state.selectedTab?.takeUnless { it.content.url == "about:homepage" }
            } else null
            val selected = try {
                requestTab()?.let { tabId ->
                    jianHomeReturn = null
                    withTimeoutOrNull(5000) {
                        store.flow(this@BrowserActivity).first { it.selectedTabId == tabId }
                    }
                    store.state.selectedTab?.takeIf { it.id == tabId }
                }
            } finally {
                jianTabChangeInProgress = false
            }
            if (selected == null || isFinishing || supportFragmentManager.isStateSaved) {
                onOpened?.invoke(false)
                return@launch
            }

            if (selected.content.private) window.addFlags(FLAG_SECURE)
            if (selected.content.url == "about:homepage") {
                if (homeSource != null && homeSource.content.private == selected.content.private) {
                    jianHomeReturn = HomeReturn(selected.id, homeSource.id)
                }
                if (focusOnAddressBar || !navigation.alreadyOnDestination(R.id.homeFragment)) {
                    navigation.navigate(HomeFragmentDirections.actionGlobalHome(focusOnAddressBar))
                }
            } else {
                openToBrowser(BrowserDirection.FromGlobal)
            }
            val mode = BrowsingMode.fromBoolean(selected.content.private)
            if (mode != currentTheme || mode != browsingModeManager.mode) browsingModeManager.mode = mode
            onOpened?.invoke(navigation.currentDestination?.id == R.id.browserFragment)
        }
    }

    internal fun canReturnToJianHomeSource(state: BrowserState): Boolean = jianHomeSource(state) != null

    private fun jianHomeSource(state: BrowserState): TabSessionState? {
        val home = state.selectedTab?.takeIf { it.content.url == "about:homepage" && !it.content.canGoBack }
            ?: return null
        val link = jianHomeReturn?.takeIf { it.homeTabId == home.id } ?: return null
        return state.tabs.firstOrNull {
            it.id == link.sourceTabId && it.content.private == home.content.private && it.content.url != "about:homepage"
        }
    }

    internal fun returnToJianHomeSource(): Boolean {
        if (navHost.navController.currentDestination?.id != R.id.homeFragment) return false
        if (jianTabChangeInProgress) return true
        val source = jianHomeSource(components.store.state) ?: return false
        showJianTab(source.id)
        return true
    }

    private fun handleJianHomeBack(): Boolean {
        if (navHost.navController.currentDestination?.id != R.id.homeFragment) return false
        if (returnToJianHomeSource()) return true
        val home = components.store.state.selectedTab ?: return false
        return home.content.url == "about:homepage" && !home.content.canGoBack && moveTaskToBack(true)
    }

    final override fun onBackPressed() {
        if (handleJianHomeBack()) return
        supportFragmentManager.primaryNavigationFragment?.childFragmentManager?.fragments?.forEach {
            if (it is UserInteractionHandler && it.onBackPressed()) {
                return
            }
        }
        super.onBackPressed()
    }

    override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? =
        when (name) {
            EngineView::class.java.name -> components.engine.createView(context, attrs).apply {
                selectionActionDelegate = JianSelectionActions(this@BrowserActivity, DefaultSelectionActionDelegate(
                        store = components.store,
                        context = context
                ))
            }.asView()
            else -> super.onCreateView(parent, name, context, attrs)
        }

    override fun getSupportActionBarAndInflateIfNecessary(): ActionBar {
        if (!isToolbarInflated) {
            navigationToolbar = binding.navigationToolbarStub.inflate() as Toolbar

            setSupportActionBar(navigationToolbar)
            // Add ids to this that we don't want to have a toolbar back button
            setupNavigationToolbar()

            isToolbarInflated = true
        }
        return supportActionBar!!
    }

    final override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        supportFragmentManager.primaryNavigationFragment?.childFragmentManager?.fragments?.forEach {
            if (it is ActivityResultHandler && it.onActivityResult(requestCode, data, resultCode)) {
                return
            }
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Suppress("SpreadOperator")
    fun setupNavigationToolbar(vararg topLevelDestinationIds: Int) {
        NavigationUI.setupWithNavController(
                navigationToolbar,
                navHost.navController,
                AppBarConfiguration.Builder(*topLevelDestinationIds).build()
        )

        navigationToolbar.setNavigationOnClickListener {
            onBackPressed()
        }
    }

    private fun openPopup(webExtensionState: WebExtensionState) {
        val fm: FragmentManager = supportFragmentManager
        val editNameDialogFragment =
            if(Utils().isTablet(this)) WebExtensionTabletPopupFragment()
            else WebExtensionPopupFragment()

        val bundle = Bundle()
        bundle.putString("web_extension_id", webExtensionState.id)
        intent.putExtra("web_extension_name", webExtensionState.name)

        editNameDialogFragment.arguments = bundle

        editNameDialogFragment.show(fm, "fragment_edit_name")
    }

    @Suppress("LongParameterList")
    fun openToBrowserAndLoad(
            searchTermOrURL: String,
            newTab: Boolean,
            from: BrowserDirection,
            customTabSessionId: String? = null,
            engine: SearchEngine? = null,
            forceSearch: Boolean = false,
            flags: EngineSession.LoadUrlFlags = EngineSession.LoadUrlFlags.none()
    ) {
        val selected = components.store.state.selectedTab
        if (customTabSessionId == null && selected?.content?.url == "about:homepage" &&
            !selected.content.canGoBack && !selected.content.canGoForward) {
            val privateMode = selected.content.private
            val isSearch = forceSearch || !searchTermOrURL.isUrl()
            val searchEngine = if (isSearch) engine ?:
                components.store.state.search.selectedOrDefaultSearchEngine(privateMode) else null
            val url = searchEngine?.buildSearchUrl(searchTermOrURL) ?: searchTermOrURL.toNormalizedUrl()
            val tabId = components.tabsUseCases.addTab(
                url = url,
                selectTab = true,
                flags = flags,
                private = privateMode,
                source = SessionState.Source.Internal.UserEntered,
                isSearch = searchEngine != null,
                searchEngineName = searchEngine?.name,
            )
            if (searchEngine != null) {
                components.store.dispatch(ContentAction.UpdateSearchTermsAction(tabId, searchTermOrURL))
            }
            if (!newTab) components.tabsUseCases.removeTab(selected.id)
            lifecycleScope.launch {
                val active = withTimeoutOrNull(5000) {
                    components.store.flow(this@BrowserActivity).first { it.selectedTabId == tabId }
                }
                if (active != null && components.store.state.selectedTabId == tabId) {
                    val destination = navHost.navController.currentDestination?.id
                    if (destination == R.id.homeFragment || destination == R.id.searchDialogFragment) {
                        openToBrowser(BrowserDirection.FromGlobal)
                    }
                }
            }
            return
        }
        openToBrowser(from, customTabSessionId)
        load(searchTermOrURL, newTab, engine, forceSearch, flags)
    }

    fun openToBrowser(from: BrowserDirection, customTabSessionId: String? = null) {
        jianHomeReturn = null
        if (navHost.navController.alreadyOnDestination(R.id.browserFragment)) return
        @IdRes val fragmentId = if (from.fragmentId != 0) from.fragmentId else null
        val directions = getNavDirections(from, customTabSessionId)
        if (directions != null) {
            navHost.navController.nav(fragmentId, directions)
        }
    }

    protected open fun getNavDirections(
            from: BrowserDirection,
            customTabSessionId: String?
    ): NavDirections? = when (from) {
        BrowserDirection.FromGlobal ->
            NavGraphDirections.actionGlobalBrowser(customTabSessionId)
        BrowserDirection.FromHome ->
            HomeFragmentDirections.actionGlobalBrowser(customTabSessionId)
        BrowserDirection.FromSearchDialog ->
            SearchDialogFragmentDirections.actionGlobalBrowser(customTabSessionId)
    }

    private fun load(
            searchTermOrURL: String,
            newTab: Boolean,
            engine: SearchEngine?,
            forceSearch: Boolean,
            flags: EngineSession.LoadUrlFlags = EngineSession.LoadUrlFlags.none()
    ) {
        if ((!forceSearch && searchTermOrURL.isUrl()) || engine == null) {
            if(newTab) {
                components.tabsUseCases.addTab.invoke(
                    searchTermOrURL.toNormalizedUrl(),
                    flags = flags,
                    private = isJianPrivateMode,
                )
            } else {
                components.sessionUseCases.loadUrl.invoke(searchTermOrURL.toNormalizedUrl(), flags)
            }
        } else {
            if (newTab) {
                val search = if (isJianPrivateMode) components.searchUseCases.newPrivateTabSearch
                    else components.searchUseCases.newTabSearch
                search.invoke(
                            searchTermOrURL,
                            SessionState.Source.Internal.UserEntered,
                            true,
                            searchEngine = engine
                    )
            } else {
                components.searchUseCases.defaultSearch.invoke(searchTermOrURL, engine)
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        this.originalContext = base
        super.attachBaseContext(base)
    }

    private data class HomeReturn(val homeTabId: String, val sourceTabId: String)

    companion object {
        private const val NAVIGATION_SHEET = "jian_browser_navigation_sheet"
        const val OPEN_TO_BROWSER = "open_to_browser"

        internal fun showTabIntent(context: Context, tabId: String): Intent =
            Intent(context, BrowserActivity::class.java)
                .setAction(AbstractMediaSessionService.ACTION_SWITCH_TAB)
                .putExtra(AbstractMediaSessionService.EXTRA_TAB_ID, tabId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
