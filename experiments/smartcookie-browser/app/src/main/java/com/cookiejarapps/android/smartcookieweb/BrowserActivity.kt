package com.cookiejarapps.android.smartcookieweb

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.AttributeSet
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.IdRes
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.drawerlayout.widget.DrawerLayout
import androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener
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
import com.cookiejarapps.android.smartcookieweb.browser.applySelectedSearchEngine
import com.cookiejarapps.android.smartcookieweb.browser.home.HomeFragmentDirections
import com.cookiejarapps.android.smartcookieweb.browser.tabs.TabsTrayFragment
import com.cookiejarapps.android.smartcookieweb.databinding.ActivityMainBinding
import com.cookiejarapps.android.smartcookieweb.ext.alreadyOnDestination
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.ext.isAppInDarkTheme
import com.cookiejarapps.android.smartcookieweb.ext.nav
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.search.SearchDialogFragmentDirections
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.cookiejarapps.android.smartcookieweb.settings.HomepageChoice
import com.cookiejarapps.android.smartcookieweb.settings.ThemeChoice
import com.cookiejarapps.android.smartcookieweb.utils.Utils
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.icons.IconRequest
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.WebExtensionState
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

    val isJianPrivateMode: Boolean
        get() = components.store.state.selectedTab?.content?.private ?: browsingModeManager.mode.isPrivate

    private val jianSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == SettingsActivity.RESULT_OPEN_BOOKMARKS && !isJianPrivateMode) {
            openJianBookmarks()
        }
    }

    internal fun openJianSettings(privateMode: Boolean = isJianPrivateMode) {
        jianSettings.launch(SettingsActivity.mainIntent(this, privateMode))
    }

    internal fun openJianBookmarks() {
        val drawerId = if (UserPreferences(this).swapDrawers) R.id.left_drawer else R.id.right_drawer
        binding.drawerLayout.openDrawer(findViewById<View>(drawerId))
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

    protected open fun getIntentSessionId(intent: SafeIntent): String? = null

    @VisibleForTesting
    internal fun isActivityColdStarted(startingIntent: Intent, activityIcicle: Bundle?): Boolean {
        return activityIcicle == null && startingIntent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        components.publicSuffixList.prefetch()

        // Private tabs live only in the current process. On recreation, follow the live selection.
        browsingModeManager = createBrowsingModeManager(
            BrowsingMode.fromBoolean(components.store.state.selectedTab?.content?.private == true)
        )
        currentTheme = browsingModeManager.mode

        binding = ActivityMainBinding.inflate(layoutInflater)
        val view = binding.root

        setContentView(view)

        if(UserPreferences(this).firstLaunch){
            UserPreferences(this).firstLaunch = false
        }

        lastToolbarPosition = UserPreferences(this).toolbarPosition

        // Differentiate between using search engine / adding to list - applySelectedSearchEngine
        // removes all custom engines from the list as adding to the list isn't supported, only
        // setting one as default. Shared with settings so no app restart is required on change.
        applySelectedSearchEngine(lifecycleScope)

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

        val rightDrawer = if(UserPreferences(this).swapDrawers) TabsTrayFragment() else BookmarkFragment()
        val leftDrawer = if(UserPreferences(this).swapDrawers) BookmarkFragment() else TabsTrayFragment()

        supportFragmentManager.beginTransaction().apply {
            replace(R.id.right_drawer, rightDrawer)
            commit()
        }

        supportFragmentManager.beginTransaction().apply {
            replace(R.id.left_drawer, leftDrawer)
            commit()
        }

        binding.drawerLayout.addDrawerListener(object : SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                (supportFragmentManager.findFragmentById(drawerView.id) as? BookmarkFragment)?.refreshRows()
            }

            override fun onDrawerClosed(drawerView: View) {
                (supportFragmentManager.findFragmentById(drawerView.id) as? TabsTrayFragment)?.closeSearch()
            }

            override fun onDrawerStateChanged(newState: Int) {
                if (newState == DrawerLayout.STATE_SETTLING && !binding.drawerLayout.isDrawerOpen(
                        GravityCompat.START
                    )
                ) {
                     val tabDrawer = if(UserPreferences(this@BrowserActivity).swapDrawers) rightDrawer else leftDrawer
                    (tabDrawer as TabsTrayFragment).notifyBrowsingModeStateChanged()
                }
            }
        })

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

    protected open fun createBrowsingModeManager(initialMode: BrowsingMode): BrowsingModeManager {
        return DefaultBrowsingModeManager(initialMode) { newMode ->
            if (!jianTabChangeInProgress && newMode != currentTheme) {
                if(!isFinishing) recreate()
            }
        }
    }

    @MainThread
    fun toggleJianPrivateMode() = changeJianTab {
        val privateMode = !isJianPrivateMode
        val recent = components.store.state.tabs.asReversed().asSequence()
            .filter { it.content.private == privateMode }
            .maxWithOrNull(compareBy<TabSessionState> { maxOf(it.lastAccess, it.lastVisibleAt) }
                .thenBy { it.createdAt })
        if (recent != null) {
            components.tabsUseCases.selectTab(recent.id)
            recent.id
        } else {
            addJianTab(privateMode)
        }
    }

    @MainThread
    internal fun openJianTab(privateMode: Boolean = isJianPrivateMode) = changeJianTab {
        addJianTab(privateMode)
    }

    internal fun showJianTab(tabId: String) = changeJianTab {
        components.tabsUseCases.selectTab(tabId)
        tabId
    }

    private fun addJianTab(privateMode: Boolean): String {
        val preferences = UserPreferences(this)
        val url = when (preferences.homepageType) {
            HomepageChoice.BLANK_PAGE.ordinal -> "about:blank"
            HomepageChoice.CUSTOM_PAGE.ordinal -> preferences.customHomepageUrl
            else -> "about:homepage"
        }
        return components.tabsUseCases.addTab(
            url,
            selectTab = true,
            startLoading = url != "about:homepage",
            private = privateMode,
        )
    }

    private fun changeJianTab(requestTab: () -> String) {
        if (jianTabChangeInProgress || isFinishing || supportFragmentManager.isStateSaved) return
        jianTabChangeInProgress = true
        lifecycleScope.launch {
            val store = components.store
            val selected = try {
                val tabId = requestTab()
                withTimeoutOrNull(5000) {
                    store.flow(this@BrowserActivity).first { it.selectedTabId == tabId }
                }
                store.state.selectedTab?.takeIf { it.id == tabId }
            } finally {
                jianTabChangeInProgress = false
            }
            if (selected == null || isFinishing || supportFragmentManager.isStateSaved) return@launch

            val navigation = navHost.navController
            if (selected.content.url == "about:homepage") {
                if (!navigation.alreadyOnDestination(R.id.homeFragment)) {
                    navigation.navigate(HomeFragmentDirections.actionGlobalHome(focusOnAddressBar = false))
                }
            } else {
                openToBrowser(BrowserDirection.FromGlobal)
            }
            val mode = BrowsingMode.fromBoolean(selected.content.private)
            if (mode != currentTheme || mode != browsingModeManager.mode) browsingModeManager.mode = mode
        }
    }

    final override fun onBackPressed() {
        for (id in intArrayOf(R.id.left_drawer, R.id.right_drawer)) {
            val drawer = findViewById<View>(id) ?: continue
            if (binding.drawerLayout.isDrawerVisible(drawer)) {
                val tabs = supportFragmentManager.findFragmentById(id) as? TabsTrayFragment
                if (tabs?.closeSearch() != true) binding.drawerLayout.closeDrawer(drawer)
                return
            }
        }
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
                selectionActionDelegate = DefaultSelectionActionDelegate(
                        store = components.store,
                        context = context
                )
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
                    private = true,
                )
            } else {
                components.sessionUseCases.loadUrl.invoke(searchTermOrURL.toNormalizedUrl(), flags)
            }
        } else {
            if (newTab) {
                components.searchUseCases.newTabSearch
                    .invoke(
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

    companion object {
        const val OPEN_TO_BROWSER = "open_to_browser"

        internal fun showTabIntent(context: Context, tabId: String): Intent =
            Intent(context, BrowserActivity::class.java)
                .setAction(AbstractMediaSessionService.ACTION_SWITCH_TAB)
                .putExtra(AbstractMediaSessionService.EXTRA_TAB_ID, tabId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
