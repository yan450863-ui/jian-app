package com.cookiejarapps.android.smartcookieweb.search.toolbar

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.annotation.VisibleForTesting
import androidx.core.view.updateLayoutParams
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import mozilla.components.browser.toolbar.BrowserToolbar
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

    init {
        view.apply {
            editMode()

            setOnUrlCommitListener {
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
            findViewById<View>(R.id.mozac_browser_toolbar_clear_view).updateLayoutParams {
                width = JianChromeStyle.dp(context, 48)
                height = width
            }

            private = isPrivate
            if (isPrivate) {
                findViewById<View>(R.id.mozac_browser_toolbar_url_view).apply {
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    isSaveEnabled = false
                    (this as? android.widget.TextView)?.let {
                        it.imeOptions = it.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                }
            }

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
    }
}
