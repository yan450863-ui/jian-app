package com.cookiejarapps.android.smartcookieweb.search

import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BrowserDirection
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.feature.tabs.TabsUseCases

/**
 * An interface that handles the view manipulation of the Search, triggered by the Interactor
 */
@Suppress("TooManyFunctions")
interface SearchController {
    fun handleUrlCommitted(url: String)
    fun handleEditingCancelled()
    fun handleTextChanged(text: String)
    fun handleUrlTapped(url: String)
    fun handleSearchTermsTapped(searchTerms: String, searchEngine: SearchEngine)
    fun handleExistingSessionSelected(tabId: String)
}

@Suppress("TooManyFunctions", "LongParameterList")
class SearchDialogController(
    private val activity: BrowserActivity,
    private val tabsUseCases: TabsUseCases,
    private val fragmentStore: SearchFragmentStore,
    private val dismissDialog: () -> Unit,
    private val clearToolbarFocus: () -> Unit,
) : SearchController {

    override fun handleUrlCommitted(url: String) {
        if (url.isBlank()) return
        openSearchOrUrl(if (url == "moz://a") "https://mozilla.org" else url)
        dismissDialog()
    }

    private fun openSearchOrUrl(url: String) {
        clearToolbarFocus()

        val searchEngine = fragmentStore.state.searchEngineSource.searchEngine

        activity.openToBrowserAndLoad(
            searchTermOrURL = url,
            newTab = false,
            from = BrowserDirection.FromSearchDialog,
            engine = searchEngine
        )
    }

    override fun handleEditingCancelled() {
        clearToolbarFocus()
    }

    override fun handleTextChanged(text: String) {
        fragmentStore.dispatch(SearchFragmentAction.UpdateQuery(text))
        fragmentStore.dispatch(
            SearchFragmentAction.AllowSearchSuggestionsInPrivateModePrompt(
                text.isNotEmpty() &&
                        activity.browsingModeManager.mode.isPrivate
            )
        )
    }

    override fun handleUrlTapped(url: String) {
        clearToolbarFocus()

        activity.openToBrowserAndLoad(
            searchTermOrURL = url,
            newTab = false,
            from = BrowserDirection.FromSearchDialog
        )
    }

    override fun handleSearchTermsTapped(searchTerms: String, searchEngine: SearchEngine) {
        if (searchEngine != fragmentStore.state.searchEngineSource.searchEngine) return
        clearToolbarFocus()

        activity.openToBrowserAndLoad(
            searchTermOrURL = searchTerms,
            newTab = false,
            from = BrowserDirection.FromSearchDialog,
            engine = searchEngine,
            forceSearch = true
        )
    }

    override fun handleExistingSessionSelected(tabId: String) {
        clearToolbarFocus()

        tabsUseCases.selectTab(tabId)

        activity.openToBrowser(
            from = BrowserDirection.FromSearchDialog
        )
    }
}
