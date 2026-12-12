package com.cookiejarapps.android.smartcookieweb.components

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.core.app.NotificationManagerCompat
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BuildConfig
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.settings.ThemeChoice
import com.cookiejarapps.android.smartcookieweb.downloads.DownloadService
import com.cookiejarapps.android.smartcookieweb.browser.JianSiteMode
import com.cookiejarapps.android.smartcookieweb.browser.SearchEngineList
import com.cookiejarapps.android.smartcookieweb.browser.JianPasswords
import com.cookiejarapps.android.smartcookieweb.browser.JianPasswordFill
import com.cookiejarapps.android.smartcookieweb.ecosystem.EcosystemPageRead
import com.cookiejarapps.android.smartcookieweb.ecosystem.TaskViewport
import com.cookiejarapps.android.smartcookieweb.browser.applicationSearchEngines
import com.cookiejarapps.android.smartcookieweb.browser.forSessionSnapshot
import com.cookiejarapps.android.smartcookieweb.browser.selectedSearchEngineId
import com.cookiejarapps.android.smartcookieweb.browser.tabs.TabKeepAlive
import com.cookiejarapps.android.smartcookieweb.browser.tabs.TabSleepStatus
import com.cookiejarapps.android.smartcookieweb.browser.withCurrentPageSnapshots
import com.cookiejarapps.android.smartcookieweb.browser.tabs.JianRecentlyClosed
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.media.MediaSessionService
import com.cookiejarapps.android.smartcookieweb.media.MediaSniffer
import com.cookiejarapps.android.smartcookieweb.offline.OfflineCapture
import com.cookiejarapps.android.smartcookieweb.offline.OfflineLibrary
import mozilla.components.browser.engine.gecko.GeckoEngine
import mozilla.components.browser.engine.gecko.fetch.GeckoViewFetchClient
import mozilla.components.browser.icons.BrowserIcons
import mozilla.components.browser.state.action.SearchAction
import mozilla.components.browser.state.action.RestoreCompleteAction
import mozilla.components.browser.state.action.TabListAction.RestoreAction.RestoreLocation
import mozilla.components.browser.state.engine.EngineMiddleware
import mozilla.components.browser.state.engine.middleware.TranslationsMiddleware
import mozilla.components.browser.session.storage.SessionStorage
import mozilla.components.browser.session.storage.AutoSave
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.SearchState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.storage.sync.PlacesHistoryStorage
import mozilla.components.browser.thumbnails.ThumbnailsMiddleware
import mozilla.components.browser.thumbnails.storage.ThumbnailStorage
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.DownloadDelegate
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme
import mozilla.components.concept.fetch.Client
import mozilla.components.feature.addons.AddonManager
import mozilla.components.feature.addons.migration.DefaultSupportedAddonsChecker
import mozilla.components.feature.addons.update.DefaultAddonUpdater
import mozilla.components.feature.app.links.AppLinksInterceptor
import mozilla.components.feature.app.links.AppLinksUseCases
import mozilla.components.feature.contextmenu.ContextMenuUseCases
import mozilla.components.feature.downloads.DownloadMiddleware
import com.cookiejarapps.android.smartcookieweb.downloads.ac.DownloadRecovery
import mozilla.components.feature.downloads.DownloadsUseCases
import mozilla.components.feature.media.MediaSessionFeature
import mozilla.components.feature.media.middleware.RecordingDevicesMiddleware
import mozilla.components.feature.pwa.ManifestStorage
import mozilla.components.feature.pwa.WebAppShortcutManager
import mozilla.components.feature.pwa.WebAppUseCases
import mozilla.components.feature.readerview.ReaderViewMiddleware
import mozilla.components.feature.search.SearchUseCases
import mozilla.components.feature.search.middleware.SearchMiddleware
import mozilla.components.feature.search.region.RegionMiddleware
import mozilla.components.feature.session.HistoryDelegate
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.session.middleware.LastAccessMiddleware
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.feature.tabs.CustomTabsUseCases
import mozilla.components.feature.webcompat.WebCompatFeature
import mozilla.components.feature.webnotifications.WebNotificationFeature
import mozilla.components.lib.publicsuffixlist.PublicSuffixList
import mozilla.components.lib.state.ext.flow
import mozilla.components.service.location.LocationService
import org.mozilla.geckoview.GeckoRuntime
import com.cookiejarapps.android.smartcookieweb.browser.spaces.BrowseSpaces
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.request.AppRequestInterceptor
import com.cookiejarapps.android.smartcookieweb.share.SaveToPDFMiddleware
import com.cookiejarapps.android.smartcookieweb.ssl.JianSiteControls
import com.cookiejarapps.android.smartcookieweb.utils.ClipboardHandler
import mozilla.components.browser.engine.gecko.ext.toContentBlockingSetting
import mozilla.components.browser.engine.gecko.permission.GeckoSitePermissionsStorage
import mozilla.components.concept.engine.EngineSession
import mozilla.components.feature.addons.amo.AMOAddonsProvider
import mozilla.components.feature.downloads.DefaultFileSizeFormatter
import mozilla.components.feature.prompts.PromptMiddleware
import mozilla.components.feature.prompts.file.FileUploadsDirCleaner
import mozilla.components.feature.sitepermissions.OnDiskSitePermissionsStorage
import mozilla.components.support.base.android.NotificationsDelegate
import mozilla.components.support.utils.DefaultDateTimeProvider
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.utils.DownloadFileUtils
import mozilla.components.support.base.worker.Frequency
import org.mozilla.geckoview.ContentBlocking
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private const val DAY_IN_MINUTES = 24 * 60L

/**
 * A [LocationService] that derives the region from the device locale.
 */
private class LocaleLocationService : LocationService {
    override suspend fun fetchRegion(readFromCache: Boolean): LocationService.Region {
        val country = Locale.getDefault().country.ifBlank { "US" }
        return LocationService.Region(country, country)
    }

    override fun hasRegionCached(): Boolean = false
}

@Suppress("LargeClass")
open class Components(private val applicationContext: Context) {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val passwords by lazy { JianPasswords(applicationContext, applicationScope) }
    internal val passwordFill by lazy { JianPasswordFill(applicationScope, passwords) }
    internal val spaces: BrowseSpaces by lazy {
        BrowseSpaces(applicationContext, runtime, engine, engineSettings, applicationScope, ecosystemPageRead)
    }
    internal val ecosystemPageRead: EcosystemPageRead by lazy {
        EcosystemPageRead(applicationScope, TaskViewport(applicationContext)) { spaces.ai.contextId }
    }
    internal val taskStore get() = ecosystemPageRead.taskStore(store)
    internal val tabKeepAlive = UserPreferences(applicationContext).let { preferences ->
        TabKeepAlive(read = { preferences.keepAliveTabIds }, write = { preferences.keepAliveTabIds = it })
    }
    internal val tabSleepStatus = TabSleepStatus()
    internal val recentlyClosed by lazy { JianRecentlyClosed.create(applicationContext) }
    internal val siteMode = JianSiteMode(applicationContext)
    internal val offlineLibrary by lazy { OfflineLibrary(applicationContext) }
    internal val offlineCapture by lazy { OfflineCapture(applicationScope, offlineLibrary) }
    internal val mediaSniffer by lazy { MediaSniffer(applicationScope) }
    companion object {
        const val BROWSER_PREFERENCES = "browser_preferences"
        const val PREF_LAUNCH_EXTERNAL_APP = "launch_external_app"
    }

    val publicSuffixList by lazy { PublicSuffixList(applicationContext) }

    val clipboardHandler by lazy { ClipboardHandler(applicationContext) }

    val fileSizeFormatter by lazy { DefaultFileSizeFormatter(applicationContext) }

    val dateTimeProvider by lazy { DefaultDateTimeProvider() }

    val downloadFileUtils: DownloadFileUtils by lazy { DefaultDownloadFileUtils(applicationContext) }

    val preferences: SharedPreferences =
            applicationContext.getSharedPreferences(BROWSER_PREFERENCES, Context.MODE_PRIVATE)


    fun darkEnabled(): PreferredColorScheme {
        val darkOn =
                (applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES
        return when {
            UserPreferences(applicationContext).webThemeChoice == ThemeChoice.DARK.ordinal -> PreferredColorScheme.Dark
            UserPreferences(applicationContext).webThemeChoice == ThemeChoice.LIGHT.ordinal -> PreferredColorScheme.Light
            darkOn -> PreferredColorScheme.Dark
            else -> PreferredColorScheme.Light
        }
    }

    val appRequestInterceptor by lazy {
        AppRequestInterceptor(applicationContext)
    }

    // Engine Settings
    private val engineSettings by lazy {
        DefaultSettings().apply {
            historyTrackingDelegate = HistoryDelegate(lazyHistoryStorage)
            downloadDelegate = object : DownloadDelegate {
                override fun guessFileName(contentDisposition: String?, url: String?, mimeType: String?): String =
                    downloadFileUtils.guessFileName(contentDisposition, url, mimeType)
            }
            requestInterceptor = appRequestInterceptor
            remoteDebuggingEnabled = UserPreferences(applicationContext).remoteDebugging
            supportMultipleWindows = true
            enterpriseRootsEnabled = UserPreferences(applicationContext).trustThirdPartyCerts
            if(!UserPreferences(applicationContext).autoFontSize){
                fontSizeFactor = UserPreferences(applicationContext).fontSizeFactor
                automaticFontSizeAdjustment = false
            }
            preferredColorScheme = darkEnabled()
            javascriptEnabled = UserPreferences(applicationContext).javaScriptEnabled
        }
    }

    private val notificationManagerCompat = NotificationManagerCompat.from(applicationContext)

    val notificationsDelegate: NotificationsDelegate by lazy {
        NotificationsDelegate(
            notificationManagerCompat,
        )
    }

    val addonUpdater by lazy {
        DefaultAddonUpdater(applicationContext, Frequency(1, TimeUnit.DAYS), store)
    }

    // Engine
    open val engine: Engine by lazy {
        GeckoEngine(applicationContext, engineSettings, runtime).also {
            WebCompatFeature.install(it)
        }
    }

    open val client: Client by lazy { GeckoViewFetchClient(applicationContext, runtime) }

    val icons by lazy { BrowserIcons(applicationContext, client) }

    // Storage
    private val lazyHistoryStorage = lazy { PlacesHistoryStorage(applicationContext) }
    val historyStorage by lazy { lazyHistoryStorage.value }

    private val sessionStorage by lazy { SessionStorage(applicationContext, engine, applicationScope = applicationScope) }

    internal suspend fun restoreSessions() {
        val snapshot = withContext(Dispatchers.IO) {
            sessionStorage.restore()?.withCurrentPageSnapshots()
        }
        if (snapshot != null) tabsUseCases.restore(snapshot, RestoreLocation.BEGINNING)
        store.dispatch(RestoreCompleteAction)
        store.flow().first { it.restoreComplete }
    }

    // Read the latest state inside the write lock so a queued autosave cannot overwrite a newer order.
    private val sessionWriteLock = Any()
    private val latestSessionSnapshot = object : AutoSave.Storage {
        override fun save(state: BrowserState): Boolean = saveLatestSessions()
    }

    internal fun autoSaveSessions() = AutoSave(store, latestSessionSnapshot,
        AutoSave.DEFAULT_INTERVAL_MILLISECONDS, applicationScope)

    private fun saveLatestSessions(): Boolean = synchronized(sessionWriteLock) {
        val current = store.state
        if (!current.restoreComplete) return@synchronized true
        try {
            sessionStorage.save(current.forSessionSnapshot(excludeTabId = ecosystemPageRead.temporaryTabId))
        } catch (_: java.io.IOException) {
            false
        }
    }

    internal fun checkpointSessions(onFailure: () -> Unit = {}) {
        applicationScope.launch {
            val saved = withContext(Dispatchers.IO) { saveLatestSessions() }
            if (!saved) onFailure()
        }
    }

    private val savedSitePermissions by lazy { OnDiskSitePermissionsStorage(applicationContext, applicationScope) }
    val permissionStorage by lazy { GeckoSitePermissionsStorage(runtime, savedSitePermissions) }
    internal val siteControls by lazy {
        JianSiteControls(
            runtime.storageController,
            permissionStorage,
            savedSitePermissions,
            publicSuffixList,
            trackingPolicy != EngineSession.TrackingProtectionPolicy.none(),
        )
    }

    val thumbnailStorage by lazy { ThumbnailStorage(applicationContext) }

    internal val builtInSearchEngines by lazy { SearchEngineList().getEngines() }

    val store by lazy {
        val searchPreferences = UserPreferences(applicationContext)
        BrowserStore(
                initialState = BrowserState(
                    desktopMode = siteMode.defaultDesktop,
                    search = SearchState(
                        applicationSearchEngines = searchPreferences.applicationSearchEngines(builtInSearchEngines),
                        userSelectedSearchEngineId = searchPreferences.selectedSearchEngineId(builtInSearchEngines),
                    ),
                ),
                middleware = (if (BuildConfig.JIAN_ECOSYSTEM) listOf(ecosystemPageRead.protectTaskTab) else emptyList()) + listOf(
                        passwords,
                        tabKeepAlive,
                        tabSleepStatus,
                        siteMode.middleware(applicationScope),
                        DownloadRecovery(applicationContext, applicationScope, downloadFileUtils),
                        DownloadMiddleware(
                                applicationContext,
                                DownloadService::class.java,
                                deleteFileFromStorage = { false },
                                downloadFileUtils = downloadFileUtils,
                        ),
                        ReaderViewMiddleware(),
                        ThumbnailsMiddleware(thumbnailStorage),
                        RegionMiddleware(
                                applicationContext,
                                LocaleLocationService(),
                                applicationScope = applicationScope
                        ),
                        SearchMiddleware(applicationContext),
                        { _, next, action ->
                            next(if (action is SearchAction.SetSearchEnginesAction) {
                                action.copy(
                                    customSearchEngines = emptyList(),
                                    userSelectedSearchEngineId = searchPreferences.selectedSearchEngineId(builtInSearchEngines),
                                    userSelectedSearchEngineName = null,
                                )
                            } else action)
                        },
                        RecordingDevicesMiddleware(applicationContext, notificationsDelegate),
                        PromptMiddleware(),
                        LastAccessMiddleware(),
                        SaveToPDFMiddleware(applicationContext),
                        TranslationsMiddleware(engine, applicationScope, isTranslationsEnabled = { true })
                ) + EngineMiddleware.create(
                    engine,
                    scope = applicationScope,
                    trimMemoryAutomatically = false,
                )
        ).apply{
            icons.install(engine, this)

            dispatch(SearchAction.RefreshSearchEnginesAction)

            WebNotificationFeature(
                    applicationContext, engine, icons, R.drawable.ic_notification,
                    permissionStorage, BrowserActivity::class.java,
                notificationsDelegate = notificationsDelegate
            )

            MediaSessionFeature(applicationContext, MediaSessionService::class.java, this).start()
        }
    }

    val sessionUseCases by lazy { SessionUseCases(store) }

    // Addons
    val addonManager by lazy {
        AddonManager(store, engine, addonCollectionProvider, addonUpdater)
    }

    val addonCollectionProvider by lazy {
        if(UserPreferences(applicationContext).customAddonCollection){
            AMOAddonsProvider(
                    applicationContext,
                    client,
                    collectionUser = UserPreferences(applicationContext).customAddonCollectionUser,
                    collectionName = UserPreferences(applicationContext).customAddonCollectionName,
                    maxCacheAgeInMinutes = 0,
            )
        }
        else{
            AMOAddonsProvider(
                    applicationContext,
                    client,
                    collectionUser = BuildConfig.VERSION_CODE.toString(),
                    collectionName = "scw",
                    maxCacheAgeInMinutes = DAY_IN_MINUTES,
                    serverURL = "https://addons.smartcookieweb.com"
            )
        }
    }

    val supportedAddonsChecker by lazy {
        DefaultSupportedAddonsChecker(
                applicationContext, Frequency(
                1,
                TimeUnit.DAYS
        )
        )
    }

    val searchUseCases by lazy {
        SearchUseCases(store, tabsUseCases, sessionUseCases)
    }

    val defaultSearchUseCase by lazy {
        { searchTerms: String ->
            searchUseCases.defaultSearch.invoke(
                    searchTerms = searchTerms,
                    searchEngine = null,
                    parentSessionId = null
            )
        }
    }
    val appLinksUseCases by lazy { AppLinksUseCases(applicationContext) }

    val appLinksInterceptor by lazy {
        AppLinksInterceptor(
                applicationContext,
                launchInApp = {
                    applicationContext.components.preferences.getBoolean(
                            PREF_LAUNCH_EXTERNAL_APP,
                            false
                    )
                }
        )
    }

    val fileUploadsDirCleaner: FileUploadsDirCleaner by lazy {
        FileUploadsDirCleaner(scope = applicationScope) { applicationContext.cacheDir }
    }

    private val runtime by lazy {
        val builder = GeckoRuntimeSettings.Builder()

        val runtimeSettings = builder
            .aboutConfigEnabled(true)
            .extensionsProcessEnabled(true)
            .debugLogging(BuildConfig.DEBUG)
            .extensionsWebAPIEnabled(true)
            .contentBlocking(trackingPolicy.toContentBlockingSetting())
            .build()

        runtimeSettings.contentBlocking.setSafeBrowsing(safeBrowsingPolicy)

        if(UserPreferences(applicationContext).safeBrowsing){
            runtimeSettings.contentBlocking.setSafeBrowsingProviders(
                ContentBlocking.GOOGLE_SAFE_BROWSING_PROVIDER,
                ContentBlocking.GOOGLE_LEGACY_SAFE_BROWSING_PROVIDER
            )
            runtimeSettings.contentBlocking.setSafeBrowsingMalwareTable(
                "goog-malware-proto",
                "goog-unwanted-proto"
            )
            runtimeSettings.contentBlocking.setSafeBrowsingPhishingTable(
                "goog-phish-proto"
            )
        }
        else {
            runtimeSettings.contentBlocking.setSafeBrowsingProviders()
            runtimeSettings.contentBlocking.setSafeBrowsingMalwareTable()
            runtimeSettings.contentBlocking.setSafeBrowsingPhishingTable()
        }

        GeckoRuntime.create(applicationContext, runtimeSettings).apply {
            autocompleteStorageDelegate = object : Autocomplete.StorageDelegate {
                override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>> =
                    GeckoResult.fromValue(emptyArray())

                override fun onLoginFetch(): GeckoResult<Array<Autocomplete.LoginEntry>> =
                    GeckoResult.fromValue(emptyArray())
            }
        }
    }

    private val trackingPolicy by lazy{
        if(UserPreferences(applicationContext).trackingProtection) EngineSession.TrackingProtectionPolicy.recommended()
        else EngineSession.TrackingProtectionPolicy.none()
    }

    private val safeBrowsingPolicy by lazy{
        if(UserPreferences(applicationContext).safeBrowsing) ContentBlocking.SafeBrowsing.DEFAULT
        else ContentBlocking.SafeBrowsing.NONE
    }

    val webAppManifestStorage by lazy { ManifestStorage(applicationContext) }
    internal val webAppShortcutManager by lazy { WebAppShortcutManager(
            applicationContext,
            client,
            webAppManifestStorage
    ) }
    val webAppUseCases by lazy { WebAppUseCases(applicationContext, store, webAppShortcutManager) }

    val tabsUseCases: TabsUseCases by lazy { TabsUseCases(store) }
    internal val customTabsUseCases by lazy { CustomTabsUseCases(store, sessionUseCases.loadUrl) }
    val downloadsUseCases: DownloadsUseCases by lazy { DownloadsUseCases(store, downloadFileUtils) }
    val contextMenuUseCases: ContextMenuUseCases by lazy { ContextMenuUseCases(store) }
}
