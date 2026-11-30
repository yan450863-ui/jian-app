package com.cookiejarapps.android.smartcookieweb.search.awesomebar

import android.content.Context
import androidx.appcompat.content.res.AppCompatResources.getDrawable
import androidx.core.graphics.BlendModeColorFilterCompat.createBlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat.SRC_IN
import androidx.core.graphics.drawable.toBitmap
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.BrowsingMode
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.CustomBookmarksStorage
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.concept.awesomebar.AwesomeBar
import mozilla.components.concept.engine.EngineSession
import mozilla.components.feature.search.SearchUseCases
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.support.ktx.android.content.getColorFromAttr
import com.cookiejarapps.android.smartcookieweb.search.SearchEngineSource
import com.cookiejarapps.android.smartcookieweb.search.SearchFragmentState
import com.cookiejarapps.android.smartcookieweb.search.isPrivateSearch
import mozilla.components.feature.awesomebar.provider.*

/**
 * View that contains and configures the BrowserAwesomeBar
 */
@Suppress("LargeClass")
class AwesomeBarView(
    private val activity: BrowserActivity,
    val interactor: AwesomeBarInteractor,
    val view: AwesomeBarWrapper,
) {
    private val sessionProvider: SessionSuggestionProvider
    private val historyStorageProvider: HistoryStorageSuggestionProvider
    private val bookmarksStorageSuggestionProvider: BookmarksStorageSuggestionProvider
    private val shortcutsEnginePickerProvider: ShortcutsSuggestionProvider
    private val defaultSearchSuggestionProvider: SearchSuggestionProvider
    private val defaultSearchActionProvider: SearchActionProvider
    private val searchSuggestionProviderMap: MutableMap<SearchEngine, List<AwesomeBar.SuggestionProvider>>
    private val providersInUse = mutableSetOf<AwesomeBar.SuggestionProvider>()

    private val loadUrlUseCase = object : SessionUseCases.LoadUrlUseCase {
        override fun invoke(
            url: String,
            flags: EngineSession.LoadUrlFlags,
            additionalHeaders: Map<String, String>?,
            originalInput: String?
        ) {
            interactor.onUrlTapped(url)
        }
    }

    private val searchUseCase = object : SearchUseCases.SearchUseCase {
        override fun invoke(
            searchTerms: String,
            searchEngine: SearchEngine?,
            parentSessionId: String?
        ) {
            interactor.onSearchTermsTapped(searchTerms)
        }
    }

    private val shortcutSearchUseCase = object : SearchUseCases.SearchUseCase {
        override fun invoke(
            searchTerms: String,
            searchEngine: SearchEngine?,
            parentSessionId: String?
        ) {
            interactor.onSearchTermsTapped(searchTerms)
        }
    }

    private val selectTabUseCase = object : TabsUseCases.SelectTabUseCase {
        override fun invoke(tabId: String) {
            interactor.onExistingSessionSelected(tabId)
        }
    }

    init {
        val components = activity.components
        val primaryTextColor = activity.getColorFromAttr(android.R.attr.textColorPrimary)

        val engineForSpeculativeConnects = when (activity.browsingModeManager.mode) {
            BrowsingMode.Normal -> components.engine
            BrowsingMode.Private -> null
        }
        sessionProvider =
            SessionSuggestionProvider(
                store = components.store,
                selectTabUseCase = selectTabUseCase,
                icons = components.icons,
                indicatorIcon = getDrawable(activity, R.drawable.ic_round_search),
                excludeSelectedSession = true,
                switchToTabDescription = activity.getString(R.string.switch_to_tab_description)
            )

        historyStorageProvider =
            HistoryStorageSuggestionProvider(
                components.historyStorage,
                loadUrlUseCase,
                components.icons,
                engineForSpeculativeConnects
            )

        bookmarksStorageSuggestionProvider =
            BookmarksStorageSuggestionProvider(
                bookmarksStorage = CustomBookmarksStorage(activity),
                loadUrlUseCase = loadUrlUseCase,
                icons = components.icons,
                engine = engineForSpeculativeConnects
            )

        val searchBitmap = getDrawable(activity, R.drawable.ic_round_search)!!.apply {
            colorFilter = createBlendModeColorFilterCompat(primaryTextColor, SRC_IN)
        }.toBitmap()

        defaultSearchSuggestionProvider =
            SearchSuggestionProvider(
                store = components.store,
                searchUseCase = searchUseCase,
                fetchClient = components.client,
                mode = SearchSuggestionProvider.Mode.MULTIPLE_SUGGESTIONS,
                icon = searchBitmap,
                showDescription = false,
                engine = engineForSpeculativeConnects,
                filterExactMatch = true,
                private = when (activity.browsingModeManager.mode) {
                    BrowsingMode.Normal -> false
                    BrowsingMode.Private -> true
                }
            )

        defaultSearchActionProvider =
            SearchActionProvider(
                store = components.store,
                searchUseCase = searchUseCase,
                icon = searchBitmap,
                showDescription = false
            )

        shortcutsEnginePickerProvider =
            ShortcutsSuggestionProvider(
                store = components.store,
                context = activity,
                selectShortcutEngine = interactor::onSearchShortcutEngineSelected
            )

        searchSuggestionProviderMap = HashMap()
    }

    fun update(context: Context, state: SearchFragmentState) {
        updateSuggestionProvidersVisibility(context, state)

        if (state.query.isNotEmpty() && state.query == state.url && !state.showSearchShortcuts) {
            return
        }

        view.onInputChanged(state.query)
    }

    private fun updateSuggestionProvidersVisibility(context: Context, state: SearchFragmentState) {
        if (state.showSearchShortcuts) {
            handleDisplayShortcutsProviders()
            return
        }

        val desired = getActiveProviders(context, state)
        for (provider in providersInUse - desired) {
            view.removeProviders(provider)
            providersInUse.remove(provider)
        }
        for (provider in desired - providersInUse) {
            view.addProviders(provider)
            providersInUse.add(provider)
        }
    }

    private fun getActiveProviders(context: Context, state: SearchFragmentState): Set<AwesomeBar.SuggestionProvider> {
        val privateSearch = activity.isPrivateSearch(state.tabId)
        val allowNetworkSuggestions = !privateSearch && state.showSearchSuggestions &&
            UserPreferences(context).searchSuggestionsEnabled

        return buildSet {
            if (!privateSearch) {
                if (state.showHistorySuggestions) add(historyStorageProvider)
                if (state.showBookmarkSuggestions) add(bookmarksStorageSuggestionProvider)
                add(sessionProvider)
            }
            val searchProviders = when (val source = state.searchEngineSource) {
                is SearchEngineSource.Default -> listOf(defaultSearchActionProvider, defaultSearchSuggestionProvider)
                is SearchEngineSource.Shortcut -> getSuggestionProviderForEngine(source.searchEngine)
                is SearchEngineSource.None -> emptyList()
            }
            for (provider in searchProviders) {
                if (allowNetworkSuggestions || provider is SearchActionProvider) add(provider)
            }
        }
    }

    private fun handleDisplayShortcutsProviders() {
        view.removeAllProviders()
        providersInUse.clear()
        providersInUse.add(shortcutsEnginePickerProvider)
        view.addProviders(shortcutsEnginePickerProvider)
    }

    private fun getSuggestionProviderForEngine(engine: SearchEngine): List<AwesomeBar.SuggestionProvider> {
        return searchSuggestionProviderMap.getOrPut(engine) {
            val components = activity.components
            val primaryTextColor = activity.getColorFromAttr(android.R.attr.textColorPrimary)

            val searchBitmap = getDrawable(activity, R.drawable.ic_round_search)!!.apply {
                colorFilter = createBlendModeColorFilterCompat(primaryTextColor, SRC_IN)
            }.toBitmap()

            val engineForSpeculativeConnects = when (activity.browsingModeManager.mode) {
                BrowsingMode.Normal -> components.engine
                BrowsingMode.Private -> null
            }

            listOf(
                SearchActionProvider(
                    searchEngine = engine,
                    store = components.store,
                    searchUseCase = shortcutSearchUseCase,
                    icon = searchBitmap
                ),
                SearchSuggestionProvider(
                    engine,
                    shortcutSearchUseCase,
                    components.client,
                    limit = 3,
                    mode = SearchSuggestionProvider.Mode.MULTIPLE_SUGGESTIONS,
                    icon = searchBitmap,
                    engine = engineForSpeculativeConnects,
                    filterExactMatch = true,
                    private = when (activity.browsingModeManager.mode) {
                        BrowsingMode.Normal -> false
                        BrowsingMode.Private -> true
                    }
                )
            )
        }
    }
}
