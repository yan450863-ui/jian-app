package com.cookiejarapps.android.smartcookieweb.search

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.view.updatePaddingRelative
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.CUSTOM_SEARCH_ID
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentSearchDialogBinding
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.ext.isAppInDarkTheme
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.search.awesomebar.AwesomeBarView
import com.cookiejarapps.android.smartcookieweb.search.toolbar.ToolbarView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.lib.state.ext.consumeFlow
import mozilla.components.lib.state.ext.consumeFrom
import mozilla.components.support.base.feature.UserInteractionHandler
import mozilla.components.support.ktx.android.view.hideKeyboard
import mozilla.components.ui.autocomplete.InlineAutocompleteEditText

typealias SearchDialogFragmentStore = SearchFragmentStore

@SuppressWarnings("LargeClass", "TooManyFunctions")
class SearchDialogFragment : AppCompatDialogFragment(), UserInteractionHandler {
    private var _binding: FragmentSearchDialogBinding? = null
    private val binding get() = _binding!!

    private lateinit var store: SearchDialogFragmentStore
    private lateinit var toolbarView: ToolbarView
    private lateinit var awesomeBarView: AwesomeBarView
    private var firstUpdate = true
    private var enginePicker: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.SearchDialogStyle)
    }

    override fun onResume() {
        super.onResume()
        dialog?.window?.let { win ->
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            WindowCompat.getInsetsController(win, win.decorView).isAppearanceLightStatusBars = !requireContext().isAppInDarkTheme()
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return object : Dialog(requireContext(), this.theme) {
            override fun onBackPressed() {
                this@SearchDialogFragment.onBackPressed()
            }
        }.apply {
            window?.let { win ->
                win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
                WindowCompat.setDecorFitsSystemWindows(win, false)
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val args by navArgs<SearchDialogFragmentArgs>()
        _binding = FragmentSearchDialogBinding.inflate(inflater, container, false)
        val view = binding.root
        val activity = requireActivity() as BrowserActivity
        val isPrivate = activity.isPrivateSearch(args.sessionId)
        if (isPrivate) {
            dialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            binding.toolbar.isSaveFromParentEnabled = false
            binding.toolbar.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        firstUpdate = true
        configureInputRow(isPrivate)

        store = SearchDialogFragmentStore(
            createInitialSearchFragmentState(
                components,
                tabId = args.sessionId,
                pastedText = args.pastedText,
                isPrivate = isPrivate,
            )
        )
        savedInstanceState?.getString(SHORTCUT_ENGINE_ID)?.let { engineId ->
            store.dispatch(SearchFragmentAction.SearchShortcutEngineSelected(engineId))
        }

        val interactor = SearchDialogInteractor(
            SearchDialogController(
                activity = activity,
                fragmentStore = store,
                dismissDialog = { dismissAllowingStateLoss() },
                clearToolbarFocus = {
                    toolbarView.view.hideKeyboard()
                    toolbarView.view.clearFocus()
                },
            )
        )

        toolbarView = ToolbarView(
            requireContext(),
            interactor,
            isPrivate,
            binding.toolbar
        )

        val awesomeBar = binding.awesomeBar

        awesomeBarView = AwesomeBarView(
            activity,
            interactor,
            awesomeBar,
            isPrivate,
            onAddressCommitted = interactor::onUrlCommitted,
        )

        awesomeBarView.view.setOnEditSuggestionListener(toolbarView.view::setSearchTerms)
        val recent = if (isPrivate) emptyList() else RecentInputs.items(requireContext())
        if (recent.isNotEmpty()) {
            binding.recentRows.addView(android.widget.TextView(requireContext()).apply {
                setText(R.string.jian_recent_queries)
                setTextColor(context.getColor(R.color.jian_browser_muted))
                textSize = 13f
            })
            recent.forEach { value ->
                binding.recentRows.addView(android.widget.TextView(requireContext()).apply {
                    text = value
                    textSize = 15f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minimumHeight = JianChromeStyle.dp(context, 44)
                    setTextColor(context.getColor(R.color.jian_browser_ink))
                    setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.jian_chrome_history, 0, 0, 0)
                    compoundDrawableTintList = ColorStateList.valueOf(context.getColor(R.color.jian_browser_muted))
                    compoundDrawablePadding = JianChromeStyle.dp(context, 12)
                    background = JianChromeStyle.background(context)
                    setOnClickListener { interactor.onUrlCommitted(value) }
                }, android.widget.LinearLayout.LayoutParams(-1, -2))
            }
        }

        components.engine.speculativeCreateSession(isPrivate)

        if (findNavController().previousBackStackEntry?.destination?.id == R.id.homeFragment) {
            // When displayed above home, dispatches the touch events to scrim area to the HomeFragment
            binding.root.background = ColorDrawable(Color.TRANSPARENT)
            dialog?.window?.decorView?.setOnTouchListener { _, event ->
                requireActivity().dispatchTouchEvent(event)
                false
            }
        }

        return view
    }

    @SuppressWarnings("LongMethod")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        consumeFlow(components.store) { flow ->
            flow.map { state -> state.search }
                .distinctUntilChanged()
                .collect { search ->
                    store.dispatch(SearchFragmentAction.UpdateSearchState(search))
                }
        }

        ViewCompat.setOnApplyWindowInsetsListener(view) { root, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            val gutter = ((root.width - safe.left - safe.right - JianChromeStyle.dp(root.context, 760)) / 2).coerceAtLeast(0)
            val centerInset = if (UserPreferences(root.context).shouldUseBottomToolbar)
                (root.height / 2 - JianChromeStyle.dp(root.context, 32)).coerceAtLeast(0) else 0
            root.updatePadding(left = safe.left + gutter, top = safe.top, right = safe.right + gutter,
                bottom = maxOf(safe.bottom, centerInset))
            insets
        }
        view.addOnLayoutChangeListener { root, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) ViewCompat.requestApplyInsets(root)
        }

        // When displayed above browser, dismisses dialog on clicking scrim area
        if (findNavController().previousBackStackEntry?.destination?.id == R.id.browserFragment) {
            binding.root.setOnClickListener {
                it.hideKeyboard()
                dismissAllowingStateLoss()
            }
        }

        binding.searchEnginesShortcutButton.setOnClickListener {
            showEnginePicker()
        }

        binding.inputRow.setOnClickListener { toolbarView.view.edit.focus() }
        binding.inputRow.isFocusable = false
        binding.inputRow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO

        binding.fillLinkFromClipboard.setOnClickListener {
            binding.fillLinkFromClipboard.isVisible = false
            if ((requireActivity() as BrowserActivity).isPrivateSearch(store.state.tabId)) return@setOnClickListener
            val clipboardUrl = components.clipboardHandler.extractURL() ?: return@setOnClickListener
            val urlView = toolbarView.view
                .findViewById<InlineAutocompleteEditText>(R.id.mozac_browser_toolbar_edit_url_view)

            urlView.requestFocus()
            toolbarView.view.edit.updateUrl(clipboardUrl)
            urlView.setSelection(urlView.length())
        }

        consumeFrom(store) {
            /*
            * firstUpdate is used to make sure we keep the awesomebar hidden on the first run
            *  of the searchFragmentDialog. We only turn it false after the user has changed the
            *  query as consumeFrom may run several times on fragment start due to state updates.
            * */
            if (it.url != it.query) firstUpdate = false
            val showSuggestions = shouldShowAwesomebar(it)
            binding.recentInputs.isVisible = binding.recentRows.childCount > 0 && !it.isPrivate && !showSuggestions
            binding.awesomeBar.visibility = if (showSuggestions) View.VISIBLE else if (binding.recentInputs.isVisible) View.GONE else View.INVISIBLE
            updateClipboardSuggestion(it)
            updateSearchEngineButton(it)
            toolbarView.update(it)
            awesomeBarView.update(requireContext(), it, showSuggestions)
        }
    }

    private fun shouldShowAwesomebar(searchFragmentState: SearchFragmentState) =
        !firstUpdate && searchFragmentState.query.isNotBlank()


    override fun onPause() {
        super.onPause()
        view?.hideKeyboard()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::store.isInitialized) {
            val shortcut = store.state.searchEngineSource as? SearchEngineSource.Shortcut
            shortcut?.let { outState.putString(SHORTCUT_ENGINE_ID, it.searchEngine.id) }
        }
    }

    override fun onDestroyView() {
        val picker = enginePicker
        enginePicker = null
        picker?.dismiss()
        super.onDestroyView()
        _binding = null
    }

    override fun onBackPressed(): Boolean {
        enginePicker?.let {
            it.dismiss()
            return true
        }
        view?.hideKeyboard()
        dismissAllowingStateLoss()
        return true
    }

    private fun configureInputRow(isPrivate: Boolean) = with(binding) {
        val context = root.context
        val fill = context.getColor(if (isPrivate) R.color.jian_browser_private_fill else R.color.jian_browser_address)
        val ink = context.getColor(if (isPrivate) R.color.jian_browser_private_ink else R.color.jian_browser_reading_ink)
        inputRow.background = JianChromeStyle.shape(context, fill, 28)
        inputRow.removeView(searchEnginesShortcutButton)
        inputRow.addView(searchEnginesShortcutButton, 0)
        inputRow.updatePaddingRelative(start = JianChromeStyle.dp(context, if (isPrivate) 12 else 4))
        val privateLabel = context.getString(R.string.jian_search_mode_private)
        searchMode.isVisible = isPrivate
        searchMode.text = privateLabel
        searchMode.contentDescription = privateLabel
        searchMode.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        searchMode.setTextColor(ink)
        searchEnginesShortcutButton.supportCompoundDrawablesTintList = ColorStateList.valueOf(ink)
        searchEnginesShortcutButton.setTextColor(ink)
        searchEnginesShortcutButton.background = JianChromeStyle.background(context)
        searchEnginesShortcutButton.stateListAnimator = null
        searchEnginesShortcutButton.letterSpacing = 0f
        val compactPrivateIcon = if (isPrivate) context.getDrawable(R.drawable.jian_chrome_private)?.mutate()?.apply {
            val size = JianChromeStyle.dp(context, 20)
            setBounds(0, 0, size, size)
            setTint(ink)
        } else null
        var compactPrivateLabel = false
        inputRow.addOnLayoutChangeListener { row, _, _, _, _, _, _, _, _ ->
            val available = row.width - row.paddingStart - row.paddingEnd
            val limit = (available / 3).coerceIn(JianChromeStyle.dp(context, 48), JianChromeStyle.dp(context, 128))
            if (searchEnginesShortcutButton.maxWidth != limit) searchEnginesShortcutButton.maxWidth = limit
            val showIcon = compactPrivateIcon != null &&
                available - limit - searchMode.paint.measureText(privateLabel) < JianChromeStyle.dp(context, 168)
            if (showIcon != compactPrivateLabel) {
                compactPrivateLabel = showIcon
                searchMode.text = if (showIcon) null else privateLabel
                searchMode.setCompoundDrawablesRelative(if (showIcon) compactPrivateIcon else null, null, null, null)
            }
        }

        positionSuggestions()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (_binding != null) positionSuggestions()
    }

    private fun positionSuggestions() = with(binding) {
        val bottom = UserPreferences(root.context).shouldUseBottomToolbar
        if (bottom != (root.indexOfChild(suggestionArea) == 0)) {
            root.removeView(suggestionArea)
            root.addView(suggestionArea, if (bottom) 0 else -1)
            suggestionArea.removeView(fillLinkFromClipboard)
            suggestionArea.addView(fillLinkFromClipboard, if (bottom) -1 else 0)
        }
    }

    private fun updateClipboardSuggestion(state: SearchFragmentState) {
        val activity = requireActivity() as BrowserActivity
        val clipboard = components.clipboardHandler
        val show = state.showClipboardSuggestions && state.query.isEmpty() && enginePicker == null &&
            !activity.isPrivateSearch(state.tabId) && clipboard.containsURL()
        binding.fillLinkFromClipboard.isVisible = show
        if (!show) return

        val url = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) clipboard.extractURL() else null
        binding.clipboardUrl.text = url
        binding.clipboardUrl.isVisible = url != null
        binding.fillLinkFromClipboard.contentDescription = listOfNotNull(binding.clipboardTitle.text, url).joinToString(", ")
    }

    private fun updateSearchEngineButton(state: SearchFragmentState) = with(binding.searchEnginesShortcutButton) {
        isVisible = state.searchEngines.size > 1
        isSelected = enginePicker != null
        val arrow = if (isSelected) R.drawable.ic_baseline_chevron_up else R.drawable.ic_baseline_chevron_down
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, arrow, 0)
        val engineName = state.searchEngineSource.searchEngine?.let(::engineName)
        text = engineName ?: getString(R.string.search_engine)
        val name = engineName?.let { getString(R.string.jian_home_search_engine, it) } ?: text
        contentDescription = name
        tooltipText = name
        ViewCompat.setStateDescription(this, getString(if (isSelected) R.string.jian_search_picker_open else R.string.jian_search_picker_closed))
    }

    private fun engineName(engine: SearchEngine): String =
        if (engine.id == CUSTOM_SEARCH_ID) getString(R.string.custom) else engine.name

    private fun showEnginePicker() {
        val ui = _binding ?: return
        if (enginePicker != null) return
        val state = store.state
        val engines = state.searchEngines
        if (engines.size < 2) return
        val selected = engines.indexOfFirst { it.id == state.searchEngineSource.searchEngine?.id }
        val labels = engines.map { engine ->
            val name = engineName(engine)
            if (engine.id == state.defaultEngine?.id) getString(R.string.jian_search_default_engine, name) else name
        }.toTypedArray()
        val input = ui.toolbar.findViewById<View>(R.id.mozac_browser_toolbar_edit_url_view)
        val inputWasFocused = input.hasFocus()
        val keyboardWasVisible = ViewCompat.getRootWindowInsets(ui.root)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        var picked = false
        val picker = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.jian_search_choose_engine)
            .setSingleChoiceItems(labels, selected) { choice, index ->
                store.dispatch(SearchFragmentAction.SearchShortcutEngineSelected(engines[index].id))
                picked = true
                choice.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        if (state.isPrivate) picker.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        picker.setOnDismissListener {
            if (enginePicker !== picker) return@setOnDismissListener
            enginePicker = null
            if (_binding !== ui) return@setOnDismissListener
            updateSearchEngineButton(store.state)
            updateClipboardSuggestion(store.state)
            if (!isResumed) return@setOnDismissListener
            if (picked || inputWasFocused) {
                input.requestFocus()
                if (keyboardWasVisible && input.hasFocus()) {
                    dialog?.window?.let { WindowCompat.getInsetsController(it, input).show(WindowInsetsCompat.Type.ime()) }
                }
            } else {
                ui.searchEnginesShortcutButton.requestFocus()
            }
        }
        enginePicker = picker
        updateSearchEngineButton(state)
        ui.fillLinkFromClipboard.isVisible = false
        if (keyboardWasVisible) ui.toolbar.hideKeyboard()
        picker.show()
    }

    private companion object {
        const val SHORTCUT_ENGINE_ID = "jian_search_shortcut_engine_id"
    }
}
