package com.cookiejarapps.android.smartcookieweb.search

import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.components.Components
import com.cookiejarapps.android.smartcookieweb.ext.components
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.state.SearchState
import mozilla.components.browser.state.state.searchEngines
import mozilla.components.browser.state.state.selectedOrDefaultSearchEngine
import mozilla.components.lib.state.Action
import mozilla.components.lib.state.State
import mozilla.components.lib.state.Store

/**
 * The [Store] for holding the [SearchFragmentState] and applying [SearchFragmentAction]s.
 */
class SearchFragmentStore(
    initialState: SearchFragmentState
) : Store<SearchFragmentState, SearchFragmentAction>(
    initialState,
    ::searchStateReducer
)

/**
 * Wraps a `SearchEngine` to give consumers the context that it was selected as a shortcut
 */
sealed class SearchEngineSource {
    abstract val searchEngine: SearchEngine?

    data object None : SearchEngineSource() {
        override val searchEngine: SearchEngine? = null
    }

    data class Default(override val searchEngine: SearchEngine) : SearchEngineSource()
    data class Shortcut(override val searchEngine: SearchEngine) : SearchEngineSource()
}

/**
 * The state for the Search Screen
 *
 * @property query The current search query string
 * @property url The current URL of the tab (if this fragment is shown for an already existing tab)
 * @property searchTerms The search terms used to search previously in this tab (if this fragment is shown
 * for an already existing tab)
 * @property searchEngineSource The current selected search engine with the context of how it was selected
 * @property defaultEngine The current default search engine (or null if none is available yet)
 * @property showSearchSuggestions Whether or not to show search suggestions from the search engine in the AwesomeBar
 * @property showSearchSuggestionsHint Whether or not to show search suggestions in private hint panel
 * @property searchEngines Engines available in the search input picker.
 * @property showClipboardSuggestions Whether or not to show clipboard suggestion in the AwesomeBar
 * @property showHistorySuggestions Whether or not to show history suggestions in the AwesomeBar
 * @property showBookmarkSuggestions Whether or not to show the bookmark suggestion in the AwesomeBar
 * @property pastedText The text pasted from the long press toolbar menu
 */
data class SearchFragmentState(
    val query: String,
    val url: String,
    val searchTerms: String,
    val searchEngineSource: SearchEngineSource,
    val defaultEngine: SearchEngine?,
    val searchEngines: List<SearchEngine>,
    val isPrivate: Boolean,
    val showSearchSuggestions: Boolean,
    val showSearchSuggestionsHint: Boolean,
    val showClipboardSuggestions: Boolean,
    val showHistorySuggestions: Boolean,
    val showBookmarkSuggestions: Boolean,
    val showSyncedTabsSuggestions: Boolean,
    val tabId: String?,
    val pastedText: String? = null
) : State

internal fun BrowserActivity.isPrivateSearch(tabId: String?): Boolean {
    val tab = tabId?.let { components.store.state.findTabOrCustomTab(it) }
    return isJianPrivateMode || browsingModeManager.mode.isPrivate || tab?.content?.private == true
}

fun createInitialSearchFragmentState(
    components: Components,
    tabId: String?,
    pastedText: String?,
    isPrivate: Boolean,
): SearchFragmentState {
    val tab = tabId?.let { components.store.state.findTab(it) }
    val url = tab?.content?.url.orEmpty()
    val search = components.store.state.search
    val engine = search.selectedOrDefaultSearchEngine(isPrivate)

    val shouldShowSearchSuggestions = true

    return SearchFragmentState(
        query = url,
        url = url,
        searchTerms = tab?.content?.searchTerms.orEmpty(),
        searchEngineSource = engine.asDefaultSource(),
        defaultEngine = engine,
        searchEngines = search.pickerEngines(),
        isPrivate = isPrivate,
        showSearchSuggestions = shouldShowSearchSuggestions,
        showSearchSuggestionsHint = false,
        showClipboardSuggestions = true,
        showHistorySuggestions = true,
        showBookmarkSuggestions = true,
        showSyncedTabsSuggestions = true,
        tabId = tabId,
        pastedText = pastedText
    )
}

/**
 * Actions to dispatch through the `SearchStore` to modify `SearchState` through the reducer.
 */
sealed class SearchFragmentAction : Action {
    data class SetShowSearchSuggestions(val show: Boolean) : SearchFragmentAction()
    data class SearchShortcutEngineSelected(val engineId: String) : SearchFragmentAction()
    data class AllowSearchSuggestionsInPrivateModePrompt(val show: Boolean) : SearchFragmentAction()
    data class UpdateQuery(val query: String) : SearchFragmentAction()

    /**
     * Updates the local `SearchFragmentState` from the global `SearchState` in `BrowserStore`.
     */
    data class UpdateSearchState(val search: SearchState) : SearchFragmentAction()
}

/**
 * The SearchState Reducer.
 */
private fun searchStateReducer(state: SearchFragmentState, action: SearchFragmentAction): SearchFragmentState {
    return when (action) {
        is SearchFragmentAction.SearchShortcutEngineSelected -> {
            val engine = state.searchEngines.firstOrNull { it.id == action.engineId } ?: return state
            val source = if (engine.id == state.defaultEngine?.id) {
                state.defaultEngine.asDefaultSource()
            } else {
                SearchEngineSource.Shortcut(engine)
            }
            state.copy(searchEngineSource = source)
        }
        is SearchFragmentAction.UpdateQuery ->
            state.copy(query = action.query)
        is SearchFragmentAction.AllowSearchSuggestionsInPrivateModePrompt ->
            state.copy(showSearchSuggestionsHint = action.show)
        is SearchFragmentAction.SetShowSearchSuggestions ->
            state.copy(showSearchSuggestions = action.show)
        is SearchFragmentAction.UpdateSearchState -> {
            val engines = action.search.pickerEngines()
            val defaultEngine = action.search.selectedOrDefaultSearchEngine(state.isPrivate)
            val previousShortcut = state.searchEngineSource as? SearchEngineSource.Shortcut
            val shortcut = engines.firstOrNull { it.id == previousShortcut?.searchEngine?.id }
            state.copy(
                defaultEngine = defaultEngine,
                searchEngines = engines,
                searchEngineSource = if (shortcut != null && shortcut.id != defaultEngine?.id) {
                    SearchEngineSource.Shortcut(shortcut)
                } else {
                    defaultEngine.asDefaultSource()
                }
            )
        }
    }
}

private fun SearchState.pickerEngines(): List<SearchEngine> =
    (applicationSearchEngines + searchEngines).distinctBy { it.id }

private fun SearchEngine?.asDefaultSource(): SearchEngineSource =
    this?.let { SearchEngineSource.Default(it) } ?: SearchEngineSource.None
