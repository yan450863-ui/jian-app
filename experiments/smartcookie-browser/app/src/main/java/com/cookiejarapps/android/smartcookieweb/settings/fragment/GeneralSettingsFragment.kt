package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.settings.HomepageChoice
import com.cookiejarapps.android.smartcookieweb.settings.websiteAddress
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.google.android.material.radiobutton.MaterialRadioButton
import com.cookiejarapps.android.smartcookieweb.browser.CUSTOM_SEARCH_ID
import com.cookiejarapps.android.smartcookieweb.browser.applySelectedSearchEngine
import com.cookiejarapps.android.smartcookieweb.browser.selectedSearchEngineId
import com.cookiejarapps.android.smartcookieweb.databinding.DialogJianSearchTemplateBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianPageTranslation
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AlertDialog as MaterialDialog


class GeneralSettingsFragment : BaseSettingsFragment() {
    private var translationPicker: MaterialDialog? = null
    private var searchEngineDialog: MaterialDialog? = null
    private var homepageDialog: MaterialDialog? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (savedInstanceState == null) arguments?.getString(EXTRA_SETTING_KEY)?.let { scrollToPreference(it) }
    }

    internal companion object {
        const val EXTRA_SETTING_KEY = "jian_setting_key"
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, s: String?) {
        addPreferencesFromResource(R.xml.preferences_general)

        val context = requireContext()
        val components = context.components
        clickableDynamicPreference(
            preference = "jian_translation_target",
            summary = JianPageTranslation.targetPreferenceLabel(context),
            onClick = { updater ->
                if (translationPicker?.isShowing != true) {
                    translationPicker = JianPageTranslation.showTargetPicker(
                        context, components.engine, viewLifecycleOwner.lifecycleScope,
                        onClosed = { updater.updateSummary(JianPageTranslation.targetPreferenceLabel(context)) },
                    )
                }
            },
        )
        switchPreference(
            preference = "jian_default_desktop",
            isChecked = components.siteMode.defaultDesktop,
            onCheckChange = { components.siteMode.setDefault(components.store, it) },
        )

        val preferences = UserPreferences(requireContext())
        switchPreference(
            preference = "jian_background_tab_sleep",
            isChecked = preferences.backgroundTabSleep,
            onCheckChange = { preferences.backgroundTabSleep = it },
        )

        switchPreference(
                preference = requireContext().resources.getString(R.string.key_javascript_enabled),
                isChecked = UserPreferences(requireContext()).javaScriptEnabled,
                onCheckChange = {
                    UserPreferences(requireContext()).javaScriptEnabled = it
                    Toast.makeText(context, requireContext().resources.getText(R.string.app_restart), Toast.LENGTH_LONG).show()
                }
        )

        val engines = components.builtInSearchEngines
        val defaultId = preferences.selectedSearchEngineId(engines)
        clickableDynamicPreference(
            preference = getString(R.string.key_search_engine),
            summary = if (defaultId == CUSTOM_SEARCH_ID) getString(R.string.custom)
                else engines.firstOrNull { it.id == defaultId }?.name,
            onClick = { updater -> pickSearchEngine(updater::updateSummary) },
        )

        switchPreference(
            preference = requireContext().resources.getString(R.string.key_search_suggestions_enabled),
            isChecked = UserPreferences(requireContext()).searchSuggestionsEnabled,
            onCheckChange = {
                UserPreferences(requireContext()).searchSuggestionsEnabled = it
                Toast.makeText(context, requireContext().resources.getText(R.string.app_restart), Toast.LENGTH_LONG).show()
            }
        )

        switchPreference(
            preference = requireContext().resources.getString(R.string.key_safe_browsing),
            isChecked = UserPreferences(requireContext()).safeBrowsing,
            onCheckChange = {
                UserPreferences(requireContext()).safeBrowsing = it
                Toast.makeText(context, requireContext().resources.getText(R.string.app_restart), Toast.LENGTH_LONG).show()
            }
        )

        switchPreference(
            preference = requireContext().resources.getString(R.string.key_tracking_protection),
            isChecked = UserPreferences(requireContext()).trackingProtection,
            onCheckChange = {
                UserPreferences(requireContext()).trackingProtection = it
                Toast.makeText(context, requireContext().resources.getText(R.string.app_restart), Toast.LENGTH_LONG).show()
            }
        )

        clickableDynamicPreference(
            preference = getString(R.string.key_homepage_type),
            summary = homepageSummary(preferences),
            onClick = ::pickHomepage,
        )

    }

    override fun onDestroyView() {
        homepageDialog?.dismiss()
        homepageDialog = null
        translationPicker?.dismiss()
        translationPicker = null
        searchEngineDialog?.dismiss()
        searchEngineDialog = null
        super.onDestroyView()
    }

    private fun homepageSummary(preferences: UserPreferences): String {
        val address = preferences.newTabUrl
        return when (address) {
            "about:homepage" -> getString(R.string.default_word)
            "about:blank" -> getString(R.string.blank_page)
            else -> address
        }
    }

    private fun pickHomepage(summary: SummaryUpdater) {
        if (homepageDialog?.isShowing == true) return
        val preferences = UserPreferences(requireContext())
        val builder = MaterialAlertDialogBuilder(requireContext())
        val context = builder.context
        val labels = resources.getStringArray(R.array.homepage_types)
        val group = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
            val inset = JianChromeStyle.dp(context, 18)
            setPaddingRelative(inset, JianChromeStyle.dp(context, 8), inset, 0)
        }
        val choices = HomepageChoice.entries.associateWith { choice ->
            MaterialRadioButton(context).apply {
                id = View.generateViewId()
                text = labels[choice.ordinal]
                minHeight = JianChromeStyle.dp(context, 48)
                group.addView(this, RadioGroup.LayoutParams(RadioGroup.LayoutParams.MATCH_PARENT,
                    RadioGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        val field = DialogJianSearchTemplateBinding.inflate(LayoutInflater.from(context))
        val input = field.searchTemplateInput
        field.searchTemplateField.setHint(R.string.jian_homepage_address)
        input.setText(preferences.customHomepageUrl)
        input.doAfterTextChanged { field.searchTemplateField.error = null }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(group)
            addView(field.root)
            setPadding(0, 0, 0, JianChromeStyle.dp(context, 8))
        }
        var choice = HomepageChoice.entries.getOrNull(preferences.homepageType) ?: HomepageChoice.VIEW
        group.check(choices.getValue(choice).id)
        field.root.isVisible = choice == HomepageChoice.CUSTOM_PAGE
        group.setOnCheckedChangeListener { _, id ->
            choice = choices.entries.firstOrNull { it.value.id == id }?.key ?: return@setOnCheckedChangeListener
            field.root.isVisible = choice == HomepageChoice.CUSTOM_PAGE
            if (!field.root.isVisible) {
                input.clearFocus()
                WindowCompat.getInsetsController(homepageDialog?.window ?: return@setOnCheckedChangeListener, input)
                    .hide(WindowInsetsCompat.Type.ime())
            }
        }
        val dialog = builder.setTitle(R.string.homepage_type)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_homepage_save, null)
            .create()
        homepageDialog = dialog
        dialog.setOnDismissListener { if (homepageDialog === dialog) homepageDialog = null }
        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val url = if (choice == HomepageChoice.CUSTOM_PAGE) websiteAddress(input.text.toString()) else null
            if (choice == HomepageChoice.CUSTOM_PAGE && url == null) {
                field.searchTemplateField.error = getString(R.string.jian_homepage_url_invalid)
                input.requestFocus()
                return@setOnClickListener
            }
            preferences.saveHomepage(choice, url)
            summary.updateSummary(homepageSummary(preferences))
            dialog.dismiss()
        }
    }

    private fun pickSearchEngine(onChanged: (String) -> Unit) {
        if (searchEngineDialog?.isShowing == true) return
        val context = requireContext()
        val preferences = UserPreferences(context)
        val engines = context.components.builtInSearchEngines
        val choices = engines.map { it.name } + getString(R.string.custom)
        val defaultId = preferences.selectedSearchEngineId(engines)
        val checkedIndex = if (defaultId == CUSTOM_SEARCH_ID) engines.size else engines.indexOfFirst { it.id == defaultId }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_search_choose_default_engine)
            .setNegativeButton(android.R.string.cancel, null)
            .setSingleChoiceItems(choices.toTypedArray(), checkedIndex) { dialog, index ->
                dialog.dismiss()
                if (index == engines.size) {
                    showCustomSearchEditor(onChanged)
                } else {
                    preferences.searchEngineChoice = index
                    preferences.customSearchEngine = false
                    context.applySelectedSearchEngine()
                    onChanged(engines[index].name)
                }
            }
            .create()
        showSearchEngineDialog(dialog)
    }

    private fun showCustomSearchEditor(onChanged: (String) -> Unit) {
        val context = requireContext()
        val preferences = UserPreferences(context)
        val builder = MaterialAlertDialogBuilder(context)
        val content = DialogJianSearchTemplateBinding.inflate(LayoutInflater.from(builder.context))
        val input = content.searchTemplateInput
        input.setText(preferences.customSearchEngineURL)
        input.setSelection(input.length())
        val dialog = builder.setTitle(R.string.custom_search_engine)
            .setMessage(R.string.custom_search_engine_details)
            .setView(content.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_search_save_engine, null)
            .create()
        showSearchEngineDialog(dialog)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val template = input.text?.toString()?.trim().orEmpty()
            if (!template.contains("{searchTerms}")) {
                content.searchTemplateField.error = getString(R.string.custom_search_engine_error)
                input.requestFocus()
                return@setOnClickListener
            }
            preferences.customSearchEngineURL = template
            preferences.customSearchEngine = true
            context.applySelectedSearchEngine()
            onChanged(getString(R.string.custom))
            dialog.dismiss()
        }
    }

    private fun showSearchEngineDialog(dialog: MaterialDialog) {
        searchEngineDialog = dialog
        dialog.setOnDismissListener { if (searchEngineDialog === dialog) searchEngineDialog = null }
        dialog.show()
    }
}
