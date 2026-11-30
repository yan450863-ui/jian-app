package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.Intent
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import com.cookiejarapps.android.smartcookieweb.*
import com.cookiejarapps.android.smartcookieweb.browser.JianSiteMode
import com.cookiejarapps.android.smartcookieweb.settings.HomepageChoice
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.history.HistoryActivity
import com.cookiejarapps.android.smartcookieweb.offline.OfflineCapture
import com.cookiejarapps.android.smartcookieweb.offline.OfflineLibraryActivity
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.selector.findCustomTabOrSelectedTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession.LoadUrlFlags


interface BrowserToolbarMenuController {
    fun handleToolbarItemInteraction(item: ToolbarMenu.Item)
}

class DefaultBrowserToolbarMenuController(
    private val store: BrowserStore,
    private val activity: BrowserActivity,
    private val navController: NavController,
    private val findInPageLauncher: () -> Unit,
    private val toggleReaderMode: (String) -> Unit,
    private val browserAnimator: BrowserAnimator,
    private val customTabSessionId: String?
) : BrowserToolbarMenuController {

    private val currentSession
        get() = store.state.findCustomTabOrSelectedTab(customTabSessionId)

    @Suppress("ComplexMethod", "LongMethod")
    override fun handleToolbarItemInteraction(item: ToolbarMenu.Item) {
        val sessionUseCases = activity.components.sessionUseCases

        when (item) {
            is ToolbarMenu.Item.Back -> {
                currentSession?.let {
                    sessionUseCases.goBack.invoke(it.id)
                }
            }
            is ToolbarMenu.Item.Forward -> {
                currentSession?.let {
                    sessionUseCases.goForward.invoke(it.id)
                }
            }
            is ToolbarMenu.Item.Reload -> {
                val flags = if (item.bypassCache) {
                    LoadUrlFlags.select(LoadUrlFlags.BYPASS_CACHE)
                } else {
                    LoadUrlFlags.none()
                }

                currentSession?.let {
                    sessionUseCases.reload.invoke(it.id, flags = flags)
                }
            }
            is ToolbarMenu.Item.Stop -> currentSession?.let {
                sessionUseCases.stopLoading.invoke(
                    it.id
                )
            }
            is ToolbarMenu.Item.Settings -> browserAnimator.captureEngineViewAndDrawStatically {
                val settings = Intent(activity, SettingsActivity::class.java)
                settings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                activity.startActivity(settings)
            }
            is ToolbarMenu.Item.RequestDesktop -> {
                currentSession?.let {
                    sessionUseCases.requestDesktopSite.invoke(
                        item.isChecked,
                        it.id
                    )
                }
            }
            is ToolbarMenu.Item.SiteDisplay -> showSiteDisplay(item)
            is ToolbarMenu.Item.Print -> {
                store.state.selectedTab?.let {
                    store.dispatch(EngineAction.PrintContentAction(it.id))
                }
            }
            is ToolbarMenu.Item.PDF -> {
                activity.components.sessionUseCases.saveToPdf.invoke()
            }
            is ToolbarMenu.Item.AddToHomeScreen -> {
                JianWebsiteShortcut.show(activity, item) { currentSession as? TabSessionState }
            }
            is ToolbarMenu.Item.InstallWebsite -> {
                JianWebsiteShortcut.install(activity, item) { currentSession as? TabSessionState }
            }
            is ToolbarMenu.Item.Share -> {
                MainScope().launch {
                    activity.components.store.state.selectedTab?.content?.let {
                        val shareIntent = Intent(Intent.ACTION_SEND)
                        shareIntent.type = "text/plain"
                        if (it.title != "") {
                            shareIntent.putExtra(Intent.EXTRA_SUBJECT, it.title)
                        }
                        shareIntent.putExtra(Intent.EXTRA_TEXT, it.url)
                        ContextCompat.startActivity(
                            activity,
                            Intent.createChooser(
                                shareIntent,
                                activity.resources.getString(R.string.mozac_selection_context_menu_share)
                            ).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            null
                        )
                    }
                }
            }

            is ToolbarMenu.Item.FindInPage -> {
                findInPageLauncher()
            }

            is ToolbarMenu.Item.ReaderMode -> {
                if (currentSession?.id == item.tabId) toggleReaderMode(item.tabId)
            }
            is ToolbarMenu.Item.SaveOffline -> saveOffline(item)
            is ToolbarMenu.Item.OpenInApp -> {
                val appLinksUseCases = activity.components.appLinksUseCases
                val getRedirect = appLinksUseCases.appLinkRedirect

                currentSession?.let {
                    val redirect = getRedirect.invoke(it.content.url)
                    redirect.appIntent?.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    appLinksUseCases.openAppLink.invoke(redirect.appIntent)
                }
            }
            is ToolbarMenu.Item.Bookmarks -> {
                val drawerLayout = activity.findViewById<DrawerLayout>(R.id.drawer_layout)
                val bookmarksDrawer =
                    if (UserPreferences(activity).swapDrawers) activity.findViewById<FrameLayout>(
                        R.id.left_drawer
                    ) else activity.findViewById(R.id.right_drawer)

                if (bookmarksDrawer != null) {
                    drawerLayout?.openDrawer(bookmarksDrawer)
                }
            }
            is ToolbarMenu.Item.History -> browserAnimator.captureEngineViewAndDrawStatically {
                val settings = Intent(activity, HistoryActivity::class.java)
                settings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                activity.startActivity(settings)
            }
            is ToolbarMenu.Item.NewTab -> {
                activity.components.tabsUseCases.addTab.invoke(
                    if (UserPreferences(activity).homepageType == HomepageChoice.VIEW.ordinal) "about:homepage" else if (UserPreferences(
                            activity
                        ).homepageType == HomepageChoice.BLANK_PAGE.ordinal
                    ) "about:blank" else UserPreferences(activity).customHomepageUrl,
                    selectTab = true
                )
            }
            is ToolbarMenu.Item.NewPrivateTab -> {
                activity.components.tabsUseCases.addTab.invoke(
                    if (UserPreferences(activity).homepageType == HomepageChoice.VIEW.ordinal) "about:homepage" else if (UserPreferences(
                            activity
                        ).homepageType == HomepageChoice.BLANK_PAGE.ordinal
                    ) "about:blank" else UserPreferences(activity).customHomepageUrl,
                    selectTab = true, private = true
                )
            }
        }
    }

    private fun saveOffline(item: ToolbarMenu.Item.SaveOffline) {
        val tab = currentSession as? TabSessionState ?: return
        if (tab.id != item.tabId || tab.content.url != item.url || !OfflineCapture.canSave(tab)) return
        val root = activity.binding.root
        val progress = Snackbar.make(root, R.string.jian_offline_saving, Snackbar.LENGTH_INDEFINITE).apply { show() }
        activity.lifecycleScope.launch {
            val result = try {
                activity.components.offlineCapture.save(tab) { currentSession as? TabSessionState }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                OfflineCapture.Result.UNAVAILABLE
            } finally {
                progress.dismiss()
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            val message = when (result) {
                OfflineCapture.Result.SAVED -> R.string.jian_offline_saved
                OfflineCapture.Result.NO_ARTICLE -> R.string.jian_offline_no_article
                OfflineCapture.Result.UNAVAILABLE -> R.string.jian_offline_save_failed
                OfflineCapture.Result.PAGE_CHANGED -> R.string.jian_offline_page_changed
                OfflineCapture.Result.FULL -> R.string.jian_offline_full
                OfflineCapture.Result.BUSY -> R.string.jian_offline_saving
            }
            Snackbar.make(root, message, Snackbar.LENGTH_LONG).apply {
                if (result == OfflineCapture.Result.SAVED || result == OfflineCapture.Result.FULL) {
                    setAction(R.string.jian_offline_library) {
                        activity.startActivity(Intent(activity, OfflineLibraryActivity::class.java))
                    }
                }
                show()
            }
        }
    }

    private fun showSiteDisplay(item: ToolbarMenu.Item.SiteDisplay) {
        fun currentSite(): TabSessionState? {
            val tab = currentSession as? TabSessionState ?: return null
            return tab.takeIf { it.id == item.tabId && !it.readerState.active &&
                JianSiteMode.host(it.content.url) == item.host }
        }

        val tab = currentSite() ?: return
        val modes = activity.components.siteMode
        val labels = arrayOf(
            activity.getString(R.string.jian_site_mode_default),
            activity.getString(R.string.jian_site_mode_mobile),
            activity.getString(R.string.jian_site_mode_desktop),
        )
        val initial = modes.choice(tab, item.host)
        var choice = initial
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.jian_site_mode_title)
            .setSingleChoiceItems(labels, initial.ordinal) { _, index ->
                choice = JianSiteMode.Choice.entries[index]
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.mozac_feature_prompts_ok) { _, _ ->
                val active = currentSite() ?: return@setPositiveButton
                if (choice == initial) return@setPositiveButton
                modes.select(active, item.host, choice)
                val desktop = modes.desired(active, item.host)
                if (desktop != active.content.desktopMode) {
                    // Upstream toggle with reload=true may remove m. from the host.
                    active.engineState.engineSession?.toggleDesktopMode(desktop, reload = false)
                    store.dispatch(ContentAction.UpdateTabDesktopMode(active.id, desktop))
                    activity.components.sessionUseCases.reload(active.id)
                }
            }
            .show()
    }
}
