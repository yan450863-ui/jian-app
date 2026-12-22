package com.cookiejarapps.android.smartcookieweb.search

import android.widget.Toast
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BrowserDirection
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ext.components
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.browser.state.selector.findTab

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
    private val fragmentStore: SearchFragmentStore,
    private val dismissDialog: () -> Unit,
    private val clearToolbarFocus: () -> Unit,
) : SearchController {

    override fun handleUrlCommitted(url: String) {
        val input = AddressBarInput.from(url) ?: return
        remember(input.text)
        openSearchOrUrl(input.text)
        dismissDialog()
    }

    private fun remember(input: String) {
        val state = fragmentStore.state
        if (!state.isPrivate && !activity.isPrivateSearch(state.tabId)) RecentInputs.add(activity, input)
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
        remember(url)
        clearToolbarFocus()

        activity.openToBrowserAndLoad(
            searchTermOrURL = url,
            newTab = false,
            from = BrowserDirection.FromSearchDialog
        )
    }

    override fun handleSearchTermsTapped(searchTerms: String, searchEngine: SearchEngine) {
        if (searchEngine != fragmentStore.state.searchEngineSource.searchEngine) return
        remember(searchTerms)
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
        val search = fragmentStore.state
        if (search.isPrivate || activity.isPrivateSearch(search.tabId)) return
        val target = activity.components.store.state.findTab(tabId)
        if (target == null || target.content.private) {
            Toast.makeText(activity, R.string.jian_search_tab_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        activity.showJianTab(target.id)
    }
}
