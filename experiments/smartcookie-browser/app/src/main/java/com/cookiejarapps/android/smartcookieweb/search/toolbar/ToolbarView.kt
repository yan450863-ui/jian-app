package com.cookiejarapps.android.smartcookieweb.search.toolbar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.view.View
import androidx.annotation.VisibleForTesting
import com.cookiejarapps.android.smartcookieweb.R
import mozilla.components.browser.toolbar.BrowserToolbar
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.support.ktx.android.view.hideKeyboard
import com.cookiejarapps.android.smartcookieweb.search.SearchFragmentState

interface ToolbarInteractor {
    fun onUrlCommitted(url: String)

    fun onEditingCanceled()

    fun onTextChanged(text: String)
}

/**
 * View that contains and configures the BrowserToolbar to only be used in its editing mode.
 */
class ToolbarView(
    private val context: Context,
    private val interactor: ToolbarInteractor,
    private val isPrivate: Boolean,
    val view: BrowserToolbar
) {

    @VisibleForTesting
    internal var isInitialized = false
    private var displayedEngine: SearchEngine? = null

    init {
        view.apply {
            editMode()

            setOnUrlCommitListener {
                hideKeyboard()
                interactor.onUrlCommitted(it)
                false
            }

            setBackgroundColor(Color.TRANSPARENT)
            edit.hint = context.getString(R.string.jian_browser_search)

            edit.colors = edit.colors.copy(
                text = context.getColor(R.color.jian_browser_ink),
                hint = context.getColor(R.color.jian_browser_muted),
                suggestionBackground = context.getColor(if (isPrivate) R.color.jian_browser_private_fill else R.color.jian_browser_selected),
                clear = context.getColor(R.color.jian_browser_muted)
            )

            edit.setUrlBackground(ColorDrawable(Color.TRANSPARENT))
            findViewById<View>(R.id.mozac_browser_toolbar_edit_url_view).importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_YES

            private = isPrivate

            setOnEditListener(object : mozilla.components.concept.toolbar.Toolbar.OnEditListener {
                override fun onCancelEditing(): Boolean {
                    interactor.onEditingCanceled()
                    return false
                }

                override fun onTextChanged(text: String) {
                    url = text
                    interactor.onTextChanged(text)
                }
            })
        }
    }

    fun update(searchState: SearchFragmentState) {
        if (!isInitialized) {
            view.url = searchState.pastedText ?: searchState.query

            if (searchState.pastedText.isNullOrEmpty()) {
                val termOrQuery = if (searchState.searchTerms.isNotEmpty()) {
                    searchState.searchTerms
                } else {
                    searchState.query
                }
                view.setSearchTerms(termOrQuery)
            }

            interactor.onTextChanged(view.url.toString())

            view.editMode()
            isInitialized = true
        }

        val searchEngine = searchState.searchEngineSource.searchEngine

        if (searchEngine != null && searchEngine !== displayedEngine) {
            val iconSize =
                context.resources.getDimensionPixelSize(R.dimen.icon_width)

            val scaledIcon = Bitmap.createScaledBitmap(
                searchEngine.icon,
                iconSize,
                iconSize,
                true
            )

            val icon = BitmapDrawable(context.resources, scaledIcon)

            view.edit.setIcon(icon, searchEngine.name)
            displayedEngine = searchEngine
        }
    }
}
