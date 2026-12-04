package com.cookiejarapps.android.smartcookieweb.search.awesomebar

import android.content.Context
import android.graphics.Bitmap
import androidx.appcompat.content.res.AppCompatResources.getDrawable
import androidx.core.graphics.BlendModeColorFilterCompat.createBlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat.SRC_IN
import androidx.core.graphics.drawable.toBitmap
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.CustomBookmarksStorage
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.search.AddressBarInput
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
    private val isPrivate: Boolean,
    private val onAddressCommitted: (String) -> Unit,
) {
    private val sessionProvider: SessionSuggestionProvider
    private val historyStorageProvider: HistoryStorageSuggestionProvider
    private val bookmarksStorageSuggestionProvider: BookmarksStorageSuggestionProvider
    private val engineForSpeculativeConnects = if (isPrivate) null else activity.components.engine
    private val searchBitmap: Bitmap
    private var currentInput: AddressBarInput? = null
    private val searchSuggestionProviderMap = mutableMapOf<SearchEngineSource, List<AwesomeBar.SuggestionProvider>>()
    private val addressProvider = object : AwesomeBar.SuggestionProvider {
        override val id = "jian_open_address"
        private val icon = getDrawable(activity, R.drawable.mozac_ic_link_24)?.apply {
            setTint(activity.getColor(R.color.jian_browser_ink))
        }?.toBitmap()

        override suspend fun onInputChanged(text: String): List<AwesomeBar.Suggestion> {
            val input = AddressBarInput.from(text)?.takeIf { it.opensAddress } ?: return emptyList()
            return listOf(AwesomeBar.Suggestion(
                provider = this,
                id = id,
                title = activity.getString(R.string.jian_search_open_address),
                description = input.text,
                icon = icon,
                score = Int.MAX_VALUE,
                onSuggestionClicked = { if (currentInput == input) onAddressCommitted(input.text) },
            ))
        }
    }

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

    private val selectTabUseCase = object : TabsUseCases.SelectTabUseCase {
        override fun invoke(tabId: String) {
            interactor.onExistingSessionSelected(tabId)
        }
    }

    init {
        val components = activity.components
        val primaryTextColor = activity.getColorFromAttr(android.R.attr.textColorPrimary)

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

        searchBitmap = getDrawable(activity, R.drawable.ic_round_search)!!.apply {
            colorFilter = createBlendModeColorFilterCompat(primaryTextColor, SRC_IN)
        }.toBitmap()
    }

    fun update(context: Context, state: SearchFragmentState, showSuggestions: Boolean) {
        val input = if (showSuggestions) AddressBarInput.from(state.query) else null
        currentInput = input
        val providers = if (input == null) emptyList() else getActiveProviders(context, state, input)
        view.updateSuggestions(input?.text.orEmpty(), providers)
    }

    private fun getActiveProviders(
        context: Context,
        state: SearchFragmentState,
        input: AddressBarInput,
    ): List<AwesomeBar.SuggestionProvider> {
        val privateSearch = isPrivate || activity.isPrivateSearch(state.tabId)
        val allowNetworkSuggestions = !privateSearch && state.showSearchSuggestions &&
            UserPreferences(context).searchSuggestionsEnabled

        return buildList {
            if (input.opensAddress) add(addressProvider)
            if (!privateSearch) {
                if (state.showHistorySuggestions) add(historyStorageProvider)
                if (state.showBookmarkSuggestions) add(bookmarksStorageSuggestionProvider)
                add(sessionProvider)
            }
            if (!input.opensAddress) {
                for (provider in getSearchProviders(state.searchEngineSource)) {
                    if (allowNetworkSuggestions || provider is SearchActionProvider) add(provider)
                }
            }
        }
    }

    private fun getSearchProviders(source: SearchEngineSource): List<AwesomeBar.SuggestionProvider> {
        val engine = source.searchEngine ?: return emptyList()
        return searchSuggestionProviderMap.getOrPut(source) {
            val components = activity.components
            val temporary = source is SearchEngineSource.Shortcut
            val searchUseCase = object : SearchUseCases.SearchUseCase {
                override fun invoke(searchTerms: String, searchEngine: SearchEngine?, parentSessionId: String?) {
                    interactor.onSearchTermsTapped(searchTerms, engine)
                }
            }

            listOf(
                SearchActionProvider(
                    searchEngine = engine,
                    store = components.store,
                    searchUseCase = searchUseCase,
                    icon = searchBitmap,
                    showDescription = temporary,
                ),
                SearchSuggestionProvider(
                    engine,
                    searchUseCase,
                    components.client,
                    limit = if (temporary) 3 else 15,
                    mode = SearchSuggestionProvider.Mode.MULTIPLE_SUGGESTIONS,
                    icon = searchBitmap,
                    engine = engineForSpeculativeConnects,
                    showDescription = temporary,
                    filterExactMatch = true,
                    private = isPrivate,
                )
            )
        }
    }
}
