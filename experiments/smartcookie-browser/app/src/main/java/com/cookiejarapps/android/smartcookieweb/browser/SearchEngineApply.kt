package com.cookiejarapps.android.smartcookieweb.browser

import android.content.Context
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import mozilla.components.browser.state.action.SearchAction
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.feature.search.ext.createApplicationSearchEngine

internal const val CUSTOM_SEARCH_ID = "jian-custom"

internal fun UserPreferences.applicationSearchEngines(builtIn: List<SearchEngine>): List<SearchEngine> {
    val url = customSearchEngineURL.takeIf { it.contains("{searchTerms}") } ?: return builtIn
    return builtIn + createApplicationSearchEngine(
        id = CUSTOM_SEARCH_ID,
        name = "Custom Search",
        url = url,
        icon = builtIn.first().icon,
    )
}

internal fun UserPreferences.selectedSearchEngineId(builtIn: List<SearchEngine>): String =
    if (customSearchEngine && customSearchEngineURL.contains("{searchTerms}")) CUSTOM_SEARCH_ID
    else builtIn.getOrElse(searchEngineChoice) { builtIn.first() }.id

fun Context.applySelectedSearchEngine() {
    val components = components
    val preferences = UserPreferences(this)
    val builtIn = components.builtInSearchEngines
    components.store.dispatch(SearchAction.ApplicationSearchEnginesLoaded(preferences.applicationSearchEngines(builtIn)))
    components.store.dispatch(SearchAction.SelectSearchEngineAction(preferences.selectedSearchEngineId(builtIn), null))
}
