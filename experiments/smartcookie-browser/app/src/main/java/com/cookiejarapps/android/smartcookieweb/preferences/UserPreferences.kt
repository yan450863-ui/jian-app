package com.cookiejarapps.android.smartcookieweb.preferences

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences
import com.cookiejarapps.android.smartcookieweb.browser.AddonSortType
import com.cookiejarapps.android.smartcookieweb.browser.BookmarkSortType
import com.cookiejarapps.android.smartcookieweb.settings.HomepageBackgroundChoice
import com.cookiejarapps.android.smartcookieweb.settings.HomepageChoice
import com.cookiejarapps.android.smartcookieweb.settings.newTabAddress
import com.cookiejarapps.android.smartcookieweb.settings.ThemeChoice
import com.cookiejarapps.android.smartcookieweb.components.toolbar.ToolbarPosition
import com.cookiejarapps.android.smartcookieweb.R
import mozilla.components.support.ktx.android.content.*

class UserPreferences(appContext: Context): PreferencesHolder {

    private val resources = appContext.resources
    private val wideWindow get() = resources.getBoolean(R.bool.jian_wide_window)

    override val preferences: SharedPreferences =
        appContext.getSharedPreferences(SCW_PREFERENCES, MODE_PRIVATE)

    // Saved values
    var bookmarkFolder by booleanPreference("save_bookmark_folder", false)
    var bookmarkFolderId by longPreference("save_bookmark_folder_id", -1L)
    var shortcutDrawerOpen by booleanPreference("shortcut_drawer", true)
    var firstLaunch by booleanPreference("first_launch", true)

    // Preferences
    var javaScriptEnabled by booleanPreference(JAVA_SCRIPT_ENABLED, true)
    var showAddonsInBar by booleanPreference(SHOW_ADDONS_IN_BAR, false)
    var searchEngineChoice by intPreference(SEARCH_ENGINE, 0)
    var customSearchEngine by booleanPreference(CUSTOM_SEARCH_ENGINE, false)
    var customSearchEngineURL by stringPreference(CUSTOM_SEARCH_ENGINE_URL, "")
    private var phonePosition by intPreference(TOOLBAR_POSITION, ToolbarPosition.BOTTOM.ordinal)
    private var tabletPosition by intPreference("tablet_toolbar_position", ToolbarPosition.TOP.ordinal)
    val toolbarPosition get() = if (wideWindow) tabletPosition else phonePosition
    var homepageType by intPreference(HOMEPAGE_TYPE, HomepageChoice.VIEW.ordinal)
    var customHomepageUrl by stringPreference(HOMEPAGE_URL, "")
    internal val newTabUrl get() = newTabAddress(homepageType, customHomepageUrl)

    internal fun saveHomepage(choice: HomepageChoice, address: String?) {
        preferences.edit().apply {
            putInt(HOMEPAGE_TYPE, choice.ordinal)
            if (choice == HomepageChoice.CUSTOM_PAGE) putString(HOMEPAGE_URL, requireNotNull(address))
        }.apply()
    }
    var webThemeChoice by intPreference(WEB_THEME_CHOICE, ThemeChoice.LIGHT.ordinal)
    var homepageBackgroundChoice by intPreference(HOMEPAGE_BACKGROUND_CHOICE, HomepageBackgroundChoice.NONE.ordinal)
    var homepageBackgroundUrl by stringPreference(HOMEPAGE_BACKGROUND_URL, "")
    var launchInApp by booleanPreference(LAUNCH_IN_APP, true)
    var customAddonCollection by booleanPreference(CUSTOM_ADDON_BOOL, false)
    var shownCollectionDisclaimer by booleanPreference(SHOWN_ADDON_DISCLAIMER, false)
    var customAddonCollectionUser by stringPreference(COLLECTION_USER, "")
    var customAddonCollectionName by stringPreference(COLLECTION_NAME, "")
    var autoFontSize by booleanPreference(AUTO_FONT_SIZE, true)
    var fontSizeFactor by floatPreference(FONT_SIZE_FACTOR, 1f)
    var hideBarWhileScrolling by booleanPreference(HIDE_URL_BAR, false)
    var stackFromBottom by booleanPreference(STACK_FROM_BOTTOM, false)
    private var phoneGrid by booleanPreference(SHOW_TABS_IN_GRID, false)
    private var tabletGrid by booleanPreference("tablet_tabs_in_grid", true)
    var showTabsInGrid: Boolean
        get() = if (wideWindow) tabletGrid else phoneGrid
        set(value) {
            if (wideWindow) tabletGrid = value else phoneGrid = value
        }
    var backgroundTabSleep by booleanPreference("jian_background_tab_sleep", false)
    internal var keepAliveTabIds: Set<String>
        get() = preferences.getStringSet("jian_keep_alive_tab_ids", null)?.toSet().orEmpty()
        set(ids) {
            val editor = preferences.edit()
            if (ids.isEmpty()) editor.remove("jian_keep_alive_tab_ids") else editor.putStringSet("jian_keep_alive_tab_ids", ids)
            editor.apply()
        }
    var saveSitePasswords by booleanPreference("jian_save_site_passwords", false)
    var swipeToRefresh by booleanPreference(SWIPE_TO_REFRESH, true)
    var swipeToolbarForTabs by booleanPreference("jian_swipe_toolbar_tabs", true)
    var remoteDebugging by booleanPreference(REMOTE_DEBUGGING, false)
    var promptExternalDownloader by booleanPreference(PROMPT_EXTERNAL_DOWNLOADER, false)
    var addonSort by intPreference(WEB_THEME_CHOICE, AddonSortType.RATING.ordinal)
    var showUrlProtocol by booleanPreference(SHOW_URL_PROTOCOL, false)
    var searchSuggestionsEnabled by booleanPreference(SEARCH_SUGGESTIONS, true)
    var safeBrowsing by booleanPreference(SAFE_BROWSING, true)
    var trackingProtection by booleanPreference(TRACKING_PROTECTION, true)
    var showShortcuts by booleanPreference(SHOW_SHORTCUTS, true)
    var loadShortcutIcons by booleanPreference(LOAD_SHORTCUT_ICONS, true)
    var trustThirdPartyCerts by booleanPreference(TRUST_THIRD_PARTY_CERTS, false)
    var barAddonsList by stringPreference(BAR_ADDONS_LIST, "")
    var bookmarkSortType by intPreference(BOOKMARK_SORT_TYPE, BookmarkSortType.MANUAL.ordinal)

    // TODO: make these configurable & clean up duplicates
    var shouldUseBottomToolbar: Boolean
        get(){
            return toolbarPosition == ToolbarPosition.BOTTOM.ordinal
        }
        set(value){
            val position = if (value) ToolbarPosition.BOTTOM.ordinal else ToolbarPosition.TOP.ordinal
            if (wideWindow) tabletPosition = position else phonePosition = position
        }

    val toolbarPositionType: ToolbarPosition
        get(){
            return if (shouldUseBottomToolbar) ToolbarPosition.BOTTOM else ToolbarPosition.TOP
        }

    companion object {
        const val SCW_PREFERENCES = "scw_preferences"

        const val JAVA_SCRIPT_ENABLED = "java_script_enabled"
        const val SHOW_ADDONS_IN_BAR = "show_addons_in_bar"
        const val SEARCH_ENGINE = "search_engine"
        const val CUSTOM_SEARCH_ENGINE = "custom_search_engine"
        const val CUSTOM_SEARCH_ENGINE_URL = "custom_search_engine_url"
        const val TOOLBAR_POSITION = "toolbar_position"
        const val HOMEPAGE_TYPE = "homepage_type"
        const val HOMEPAGE_URL = "homepage_url"
        const val WEB_THEME_CHOICE = "web_theme_choice"
        const val LAUNCH_IN_APP = "launch_in_app"
        const val CUSTOM_ADDON_BOOL = "custom_addon_bool"
        const val SHOWN_ADDON_DISCLAIMER = "shown_disclaimer"
        const val COLLECTION_NAME = "collection_name"
        const val COLLECTION_USER = "collection_user"
        const val AUTO_FONT_SIZE = "auto_font_size"
        const val FONT_SIZE_FACTOR = "font_size_factor"
        const val HIDE_URL_BAR = "hide_url_bar"
        const val STACK_FROM_BOTTOM = "stack_from_bottom"
        const val SHOW_TABS_IN_GRID = "show_tabs_in_grid"
        const val SWIPE_TO_REFRESH = "swipe_to_refresh"
        const val REMOTE_DEBUGGING = "remote_debugging"
        const val PROMPT_EXTERNAL_DOWNLOADER = "prompt_external_downloader"
        const val SHOW_URL_PROTOCOL = "show_url_protocol"
        const val SEARCH_SUGGESTIONS = "search_suggestions"
        const val SAFE_BROWSING = "safe_browsing"
        const val TRACKING_PROTECTION = "tracking_protection"
        const val SHOW_SHORTCUTS = "show_shortcuts"
        const val TRUST_THIRD_PARTY_CERTS = "trust_third_party_certs"
        const val HOMEPAGE_BACKGROUND_CHOICE = "homepage_background_choice"
        const val HOMEPAGE_BACKGROUND_URL = "homepage_background_url"
        const val LOAD_SHORTCUT_ICONS = "load_shortcut_icons"
        const val BAR_ADDONS_LIST = "bar_addons_list"
        const val BOOKMARK_SORT_TYPE = "bookmark_sort_type"
    }
}
