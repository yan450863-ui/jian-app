package com.cookiejarapps.android.smartcookieweb.search.awesomebar

import android.content.Context
import android.util.AttributeSet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.ToolbarPosition
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.theme.FirefoxTheme
import mozilla.components.compose.browser.awesomebar.AwesomeBar
import mozilla.components.compose.browser.awesomebar.AwesomeBarDefaults
import mozilla.components.compose.browser.awesomebar.AwesomeBarOrientation
import mozilla.components.concept.awesomebar.AwesomeBar

class AwesomeBarWrapper @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AbstractComposeView(context, attrs, defStyleAttr), AwesomeBar {
    private data class SuggestionInput(val text: String, val providers: List<AwesomeBar.SuggestionProvider>)

    private val input = mutableStateOf(SuggestionInput("", emptyList()))
    private var onEditSuggestionListener: ((String) -> Unit)? = null
    private var onStopListener: (() -> Unit)? = null

    @Composable
    override fun Content() {
        val current = input.value
        if (current.providers.isEmpty()) {
            return
        }

        val orientation = if (UserPreferences(context).toolbarPosition == ToolbarPosition.TOP.ordinal) {
            AwesomeBarOrientation.TOP
        } else {
            AwesomeBarOrientation.BOTTOM
        }

        FirefoxTheme {
            AwesomeBar(
                text = current.text,
                orientation = orientation,
                providers = current.providers,
                colors = AwesomeBarDefaults.colors(
                    background = Color.Transparent,
                    title = Color(context.getColor(R.color.jian_browser_ink)),
                    description = Color(context.getColor(R.color.jian_browser_muted)),
                    autocompleteIcon = Color(context.getColor(R.color.jian_browser_muted))
                ),
                onSuggestionClicked = { suggestionItem ->
                    suggestionItem.onSuggestionClicked?.invoke()
                    onStopListener?.invoke()
                },
                onAutoComplete = { suggestion ->
                    onEditSuggestionListener?.invoke(suggestion.editSuggestion!!)
                },
                onRemoveClicked = { }
            )
        }
    }

    internal fun updateSuggestions(text: String, providers: List<AwesomeBar.SuggestionProvider>) {
        input.value = SuggestionInput(text, providers)
    }

    override fun addProviders(vararg providers: AwesomeBar.SuggestionProvider) {
        input.value = input.value.copy(providers = input.value.providers + providers)
    }

    override fun containsProvider(provider: AwesomeBar.SuggestionProvider): Boolean {
        return input.value.providers.any { current -> current.id == provider.id }
    }

    override fun onInputChanged(text: String) {
        input.value = input.value.copy(text = text)
    }

    override fun removeAllProviders() {
        input.value = input.value.copy(providers = emptyList())
    }

    override fun removeProviders(vararg providers: AwesomeBar.SuggestionProvider) {
        input.value = input.value.copy(providers = input.value.providers - providers.toSet())
    }

    override fun setOnEditSuggestionListener(listener: (String) -> Unit) {
        onEditSuggestionListener = listener
    }

    override fun setOnStopListener(listener: () -> Unit) {
        onStopListener = listener
    }

    override fun updateHiddenSuggestions(hiddenSuggestions: Set<AwesomeBar.GroupedSuggestion>) {
        // This wrapper does not support hiding grouped suggestions.
    }

    override fun setOnRemoveSuggestionButtonClicked(listener: (AwesomeBar.GroupedSuggestion) -> Unit) {
        // This wrapper does not support removing grouped suggestions.
    }
}
