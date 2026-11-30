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
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.BrowserDirection
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentSearchDialogBinding
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.components.toolbar.ToolbarPosition
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.ext.isAppInDarkTheme
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.search.awesomebar.AwesomeBarView
import com.cookiejarapps.android.smartcookieweb.search.toolbar.ToolbarView
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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

    private lateinit var interactor: SearchDialogInteractor
    private lateinit var store: SearchDialogFragmentStore
    private lateinit var toolbarView: ToolbarView
    private lateinit var awesomeBarView: AwesomeBarView
    private var firstUpdate = true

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
        firstUpdate = true
        configureInputRow(isPrivate)

        store = SearchDialogFragmentStore(
            createInitialSearchFragmentState(
                components,
                tabId = args.sessionId,
                pastedText = args.pastedText
            )
        )

        interactor = SearchDialogInteractor(
            SearchDialogController(
                activity = activity,
                store = components.store,
                tabsUseCases = components.tabsUseCases,
                fragmentStore = store,
                navController = findNavController(),
                dismissDialog = { dismissAllowingStateLoss() },
                clearToolbarFocus = {
                    toolbarView.view.hideKeyboard()
                    toolbarView.view.clearFocus()
                },
                focusToolbar = { toolbarView.view.edit.focus() }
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
            awesomeBar
        )

        binding.awesomeBar.setOnTouchListener { _, _ ->
            view.hideKeyboard()
            false
        }

        awesomeBarView.view.setOnEditSuggestionListener(toolbarView.view::setSearchTerms)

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
            root.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
            insets
        }

        // When displayed above browser, dismisses dialog on clicking scrim area
        if (findNavController().previousBackStackEntry?.destination?.id == R.id.browserFragment) {
            binding.root.setOnClickListener {
                it.hideKeyboard()
                dismissAllowingStateLoss()
            }
        }

        binding.searchEnginesShortcutButton.setOnClickListener {
            interactor.onSearchShortcutsButtonClicked()
        }

        binding.inputRow.setOnClickListener { toolbarView.view.edit.focus() }
        binding.inputRow.isFocusable = false
        binding.inputRow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO

        binding.fillLinkFromClipboard.setOnClickListener {
            val clipboardUrl = requireContext().components.clipboardHandler.extractURL() ?: return@setOnClickListener
            val urlView = toolbarView.view
                .findViewById<InlineAutocompleteEditText>(R.id.mozac_browser_toolbar_edit_url_view)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                toolbarView.view.edit.updateUrl(clipboardUrl)
                binding.fillLinkFromClipboard.isVisible = false
                urlView.setSelection(clipboardUrl.length)
            } else {
                view.hideKeyboard()
                toolbarView.view.clearFocus()
                (activity as BrowserActivity)
                    .openToBrowserAndLoad(
                        searchTermOrURL = clipboardUrl,
                        newTab = store.state.tabId == null,
                        from = BrowserDirection.FromSearchDialog,
                    )
            }
            requireContext().components.clipboardHandler.text = null
        }

        consumeFrom(store) {
            /*
            * firstUpdate is used to make sure we keep the awesomebar hidden on the first run
            *  of the searchFragmentDialog. We only turn it false after the user has changed the
            *  query as consumeFrom may run several times on fragment start due to state updates.
            * */
            if (it.url != it.query) firstUpdate = false
            binding.awesomeBar.visibility = if (shouldShowAwesomebar(it)) View.VISIBLE else View.INVISIBLE
            updateClipboardSuggestion(it)
            updateSearchShortcutsIcon(it)
            toolbarView.update(it)
            awesomeBarView.update(requireContext(), it)
        }
    }

    private fun shouldShowAwesomebar(searchFragmentState: SearchFragmentState) =
        !firstUpdate && searchFragmentState.query.isNotBlank() || searchFragmentState.showSearchShortcuts


    override fun onPause() {
        super.onPause()
        view?.hideKeyboard()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun onBackPressed(): Boolean {
        view?.hideKeyboard()
        dismissAllowingStateLoss()
        return true
    }

    private fun configureInputRow(isPrivate: Boolean) = with(binding) {
        val context = root.context
        val fill = context.getColor(if (isPrivate) R.color.jian_browser_private_fill else R.color.jian_browser_address)
        val ink = context.getColor(if (isPrivate) R.color.jian_browser_private_ink else R.color.jian_browser_reading_ink)
        inputRow.background = JianChromeStyle.shape(context, fill, 16)
        searchMode.setText(if (isPrivate) R.string.jian_search_mode_private else R.string.jian_search_mode_normal)
        searchMode.setTextColor(ink)
        searchEnginesShortcutButton.imageTintList = ColorStateList.valueOf(ink)
        searchEnginesShortcutButton.background = JianChromeStyle.background(context)

        if (UserPreferences(context).toolbarPosition == ToolbarPosition.BOTTOM.ordinal) {
            root.removeView(suggestionArea)
            root.addView(suggestionArea, 0)
            suggestionArea.removeView(fillLinkFromClipboard)
            suggestionArea.addView(fillLinkFromClipboard)
        }
    }

    private fun updateClipboardSuggestion(state: SearchFragmentState) {
        val activity = requireActivity() as BrowserActivity
        val clipboard = components.clipboardHandler
        val show = state.showClipboardSuggestions && state.query.isEmpty() &&
            !activity.isPrivateSearch(state.tabId) && clipboard.containsURL()
        binding.fillLinkFromClipboard.isVisible = show
        if (!show) return

        val url = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) clipboard.extractURL() else null
        binding.clipboardUrl.text = url
        binding.clipboardUrl.isVisible = url != null
        binding.fillLinkFromClipboard.contentDescription = listOfNotNull(binding.clipboardTitle.text, url).joinToString(", ")
    }

    private fun updateSearchShortcutsIcon(state: SearchFragmentState) = with(binding.searchEnginesShortcutButton) {
        isVisible = state.areShortcutsAvailable
        isSelected = state.showSearchShortcuts
        setImageResource(if (isSelected) R.drawable.ic_baseline_chevron_up else R.drawable.ic_baseline_chevron_down)
    }
}
