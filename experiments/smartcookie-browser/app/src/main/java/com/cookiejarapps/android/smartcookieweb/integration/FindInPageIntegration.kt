package com.cookiejarapps.android.smartcookieweb.integration

import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.doOnTextChanged
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import kotlin.math.ceil
import mozilla.components.browser.state.selector.findCustomTabOrSelectedTab
import mozilla.components.browser.state.state.content.FindResultState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineView
import mozilla.components.feature.findinpage.FindInPageFeature
import mozilla.components.feature.findinpage.view.FindInPageBar
import mozilla.components.feature.findinpage.view.FindInPageView
import mozilla.components.support.ktx.android.view.hideKeyboard
import mozilla.components.support.base.feature.LifecycleAwareFeature

@Suppress("UndocumentedPublicClass")
class FindInPageIntegration(
    private val store: BrowserStore,
    private val sessionId: String? = null,
    stub: ViewStub,
    private val engineView: EngineView,
    private val prepareLayout: (Int) -> Unit,
    private val restorePreviousLayout: () -> Unit
) : InflationAwareFeature(stub) {
    override fun onViewInflated(view: View): LifecycleAwareFeature {
        return FindInPageFeature(store, FindBarFeedback(view as FindInPageBar, prepareLayout), engineView) {
            restorePreviousLayout()

            view.visibility = View.GONE
        }
    }

    override fun onLaunch(view: View, feature: LifecycleAwareFeature) {
        store.state.findCustomTabOrSelectedTab(sessionId)?.let { tab ->
            prepareLayout(view.layoutParams.height)

            view.visibility = View.VISIBLE
            (feature as FindInPageFeature).bind(tab)
        }
    }
}

private class FindBarFeedback(
    private val bar: FindInPageBar,
    private val onBarHeightChanged: (Int) -> Unit,
) : FindInPageView by bar {
    private val context = bar.context
    private val query = bar.findViewById<EditText>(R.id.find_in_page_query_text)
    private val resultText = bar.findViewById<TextView>(R.id.find_in_page_result_text)
    private val previous = bar.findViewById<ImageButton>(R.id.find_in_page_prev_btn)
    private val next = bar.findViewById<ImageButton>(R.id.find_in_page_next_btn)
    private val close = bar.findViewById<ImageButton>(R.id.find_in_page_close_btn)

    init {
        val inset = JianChromeStyle.dp(context, 8)
        query.apply {
            setBackgroundResource(R.drawable.jian_tab_search_field)
            updatePaddingRelative(start = inset, end = inset)
            updateLayoutParams<ConstraintLayout.LayoutParams> {
                height = JianChromeStyle.dp(context, 48)
                marginStart = inset
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            }
            isSaveEnabled = false
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnKeyListener { _, keyCode, event ->
                val enter = keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                val backwards = event.hasModifiers(KeyEvent.META_SHIFT_ON)
                if (!enter || event.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0 ||
                    (!backwards && !event.hasNoModifiers())) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val direction = if (backwards) previous else next
                    if (direction.isEnabled) direction.performClick()
                }
                true
            }
            setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) false else {
                    hideKeyboard()
                    true
                }
            }
            doOnTextChanged { text, _, _, _ ->
                showStatus(if (text.isNullOrBlank()) null else R.string.jian_find_counting)
            }
        }
        resultText.apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        for (button in listOf(previous, next, close)) {
            button.background = JianChromeStyle.background(context)
            button.imageTintList = JianChromeStyle.ink(context)
            button.tooltipText = button.contentDescription
        }
        adaptLayout(inset)
        showStatus(null)
    }

    private fun adaptLayout(inset: Int) {
        val resultGap = JianChromeStyle.dp(context, 4)
        val rowHeight = bar.layoutParams.height
        val controlSize = JianChromeStyle.dp(context, 48)
        val strings = listOf(
            context.getString(R.string.jian_find_counting),
            context.getString(R.string.jian_find_no_matches),
            context.getString(R.string.jian_find_count_unknown),
            context.getString(R.string.mozac_feature_findindpage_result, 9999, 9999),
        )
        val resultWidth = maxOf(JianChromeStyle.dp(context, 64), ceil(strings.maxOf(resultText.paint::measureText)).toInt())
        val singleRowMinimum = inset + JianChromeStyle.dp(context, 112) + resultWidth + 2 * resultGap + 3 * controlSize
        val singleRow = ConstraintSet().apply {
            clone(bar)
            constrainWidth(resultText.id, resultWidth)
            setMargin(resultText.id, ConstraintSet.START, resultGap)
            setMargin(resultText.id, ConstraintSet.END, resultGap)
        }
        val stacked = ConstraintSet().apply {
            clone(singleRow)
            connect(query.id, ConstraintSet.END, close.id, ConstraintSet.START, resultGap)
            connect(close.id, ConstraintSet.START, query.id, ConstraintSet.END)
            clear(query.id, ConstraintSet.BOTTOM)
            clear(close.id, ConstraintSet.BOTTOM)
            val centerOffset = (rowHeight - controlSize) / 2
            setMargin(query.id, ConstraintSet.TOP, centerOffset)
            setMargin(close.id, ConstraintSet.TOP, centerOffset)
            connect(resultText.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, inset)
            connect(next.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            constrainWidth(resultText.id, ConstraintSet.MATCH_CONSTRAINT)
            for (view in listOf(resultText, previous, next)) {
                setMargin(view.id, ConstraintSet.TOP, rowHeight)
            }
        }
        singleRow.applyTo(bar)
        var isStacked = false
        bar.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val width = right - left
            val needsStacking = width < singleRowMinimum
            if (width > 0 && isStacked != needsStacking && bar.visibility == View.VISIBLE) {
                isStacked = needsStacking
                val height = if (isStacked) rowHeight + controlSize else rowHeight
                (if (isStacked) stacked else singleRow).applyTo(bar)
                bar.updateLayoutParams<ViewGroup.LayoutParams> { this.height = height }
                onBarHeightChanged(height)
            }
        }
    }

    override fun clear() {
        bar.hideKeyboard()
        bar.clear()
        showStatus(null)
    }

    override fun displayResult(result: FindResultState) {
        if (query.text.isNullOrBlank()) return
        when {
            !result.isDoneCounting -> showStatus(R.string.jian_find_counting)
            result.numberOfMatches == 0 -> showStatus(R.string.jian_find_no_matches)
            result.numberOfMatches < 0 -> showStatus(R.string.jian_find_count_unknown, canNavigate = true)
            else -> {
                bar.displayResult(result)
                setNavigationEnabled(result.numberOfMatches > 1)
            }
        }
    }

    private fun showStatus(message: Int?, canNavigate: Boolean = false) {
        resultText.text = message?.let(context::getText)
        resultText.contentDescription = null
        setNavigationEnabled(canNavigate)
    }

    private fun setNavigationEnabled(enabled: Boolean) {
        previous.isEnabled = enabled
        next.isEnabled = enabled
    }
}
