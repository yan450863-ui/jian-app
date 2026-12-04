package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.app.AlertDialog
import android.content.DialogInterface
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.settings.HomepageChoice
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

        clickablePreference(
                preference = resources.getString(R.string.key_homepage_type),
                onClick = { pickHomepage() }
        )

    }

    override fun onDestroyView() {
        translationPicker?.dismiss()
        translationPicker = null
        searchEngineDialog?.dismiss()
        searchEngineDialog = null
        super.onDestroyView()
    }

    private fun pickHomepage(){
        val startingChoice = UserPreferences(requireContext()).homepageType
        val singleItems = resources.getStringArray(R.array.homepage_types).toMutableList()
        val checkedItem = UserPreferences(requireContext()).homepageType

        MaterialAlertDialogBuilder(requireContext())
                .setTitle(resources.getString(R.string.homepage_type))
                .setNeutralButton(resources.getString(R.string.cancel)) { _, _ ->
                    UserPreferences(requireContext()).homepageType = startingChoice
                }
                .setPositiveButton(resources.getString(R.string.mozac_feature_prompts_ok)) { _, _ ->}
                .setSingleChoiceItems(singleItems.toTypedArray(), checkedItem) { dialog, which ->
                    UserPreferences(requireContext()).homepageType = which
                    if(UserPreferences(requireContext()).homepageType == HomepageChoice.CUSTOM_PAGE.ordinal){
                        val builder = AlertDialog.Builder(context)
                        builder.setTitle(R.string.custom_page)

                        val input = EditText(context)
                        input.inputType = InputType.TYPE_CLASS_TEXT
                        builder.setView(input)

                        input.setText(UserPreferences(requireContext()).customHomepageUrl)

                        builder.setPositiveButton(
                            "OK"
                        ) { dialog, which ->
                            UserPreferences(requireContext()).customHomepageUrl = input.text.toString()
                            Toast.makeText(context, requireContext().resources.getText(R.string.app_restart), Toast.LENGTH_LONG).show()
                        }
                        builder.setNegativeButton(
                            "Cancel"
                        ) { dialog, which ->

                        }

                        builder.show()
                    }
                }
                .show()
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
