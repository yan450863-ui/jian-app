package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.content.Context
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.addons.JianAddon
import com.cookiejarapps.android.smartcookieweb.addons.JianScriptTools
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle.Tone
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity

class SettingsFragment : PreferenceFragmentCompat() {
    private val browserRequest = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { if (isAdded) updateDefaultBrowser() }

    private var query = ""
    private var expanded = false
    private lateinit var sections: Map<PreferenceCategory, List<Preference>>
    private lateinit var quickSettings: PreferenceCategory
    private lateinit var empty: Preference
    private lateinit var aliases: Map<String, String>

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_headers, rootKey)
        val settings = requireActivity() as SettingsActivity
        val privateMode = settings.privateMode
        findPreference<PreferenceCategory>("header_extensions")?.isVisible = !privateMode
        headerAction("header_default_browser", R.drawable.jian_chrome_home_add, Tone.System) { context ->
            val fallback = android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            val intent = if (android.os.Build.VERSION.SDK_INT >= 29) {
                val roles = context.getSystemService(android.app.role.RoleManager::class.java)
                val browser = android.app.role.RoleManager.ROLE_BROWSER
                if (roles != null && roles.isRoleAvailable(browser) && !roles.isRoleHeld(browser))
                    roles.createRequestRoleIntent(browser) else fallback
            } else fallback
            if (runCatching { browserRequest.launch(intent) }.isFailure &&
                runCatching { startActivity(fallback) }.isFailure) {
                android.widget.Toast.makeText(context, "请在系统设置的默认应用中选择浏览器", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        headerIcon("header_general", R.drawable.ic_settings_general, Tone.System)
        headerIcon("header_customization", R.drawable.ic_settings_customize, Tone.Reading)
        headerIcon("header_video", R.drawable.jian_chrome_download, Tone.Download)
        findPreference<Preference>("header_video")?.isVisible = !privateMode
        headerIcon("header_privacy", R.drawable.ic_settings_shield, Tone.Private)
        headerAction("header_ad_blocking", R.drawable.jian_chrome_shield, Tone.Extension, !privateMode) {
            JianScriptTools.open(it, JianAddon.BlockAds)
        }
        headerAction("header_scripts", R.drawable.jian_chrome_script, Tone.Extension, !privateMode) {
            JianScriptTools.open(it, JianAddon.Scripts)
        }
        headerAction("header_downloads", R.drawable.jian_chrome_download, if (privateMode) Tone.Private else Tone.Download) {
            JianDownloadsActivity.open(it, privateMode)
        }
        if (privateMode) findPreference<Preference>("header_downloads")?.setTitle(R.string.jian_downloads_private)
        headerAction("header_history", R.drawable.jian_chrome_history, Tone.Library, !privateMode) {
            settings.showHistory()
        }
        headerAction("header_bookmarks", R.drawable.jian_chrome_bookmark, Tone.Library, !privateMode) {
            settings.showBookmarks()
        }
        headerAction("header_offline", R.drawable.jian_chrome_archive, Tone.Library, !privateMode) {
            settings.showOfflineLibrary()
        }
        headerIcon("header_backup", R.drawable.ic_settings_import_export, Tone.Library)
        findPreference<Preference>("header_backup")?.isVisible = !privateMode
        headerIcon("header_advanced", R.drawable.ic_settings_advanced, Tone.System)
        findPreference<Preference>("header_multi_app")?.isVisible = !privateMode
        headerIcon("header_multi_app", R.drawable.ic_settings_general, Tone.System)
        headerIcon("header_about", R.drawable.ic_settings_about, Tone.Reading)

        sections = (0 until preferenceScreen.preferenceCount).mapNotNull {
            (preferenceScreen.getPreference(it) as? PreferenceCategory)?.takeIf { category -> category.isVisible }
        }.associateWith { category ->
            (0 until category.preferenceCount).map(category::getPreference).filter { it.isVisible }
        }
        quickSettings = PreferenceCategory(requireContext()).apply {
            order = Int.MIN_VALUE
            setTitle(R.string.jian_settings_quick_results)
        }
        preferenceScreen.addPreference(quickSettings)
        addQuickSetting("quick_translation", R.string.jian_translation_target, "jian_translation_target",
            R.drawable.jian_chrome_translate, Tone.Reading)
        addQuickSetting("quick_engine", R.string.jian_search_choose_default_engine, getString(R.string.key_search_engine),
            R.drawable.jian_chrome_search, Tone.System)
        empty = Preference(requireContext()).apply {
            setTitle(R.string.jian_settings_no_results)
            isSelectable = false
            isPersistent = false
        }
        preferenceScreen.addPreference(empty)
        aliases = mapOf(
            "header_ad_blocking" to getString(R.string.jian_settings_ad_terms),
            "header_scripts" to getString(R.string.jian_settings_script_terms),
            "header_bookmarks" to getString(R.string.jian_settings_bookmark_terms),
            "header_backup" to getString(R.string.jian_html_search_terms),
            "quick_translation" to getString(R.string.jian_settings_translation_terms),
            "quick_engine" to getString(R.string.jian_settings_engine_terms),
        )
        expanded = !privateMode && savedInstanceState?.getBoolean(SEARCH_EXPANDED) == true
        query = if (expanded) savedInstanceState?.getString(SEARCH_QUERY).orEmpty() else ""
        applyQuery()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val settings = requireActivity() as SettingsActivity
        val owner = viewLifecycleOwner
        settings.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
                inflater.inflate(R.menu.jian_settings_search, menu)
                val item = menu.findItem(R.id.jian_settings_search)
                val input = item.actionView as SearchView
                input.queryHint = getString(R.string.jian_settings_search)
                input.setSaveFromParentEnabled(false)
                input.findViewById<SearchView.SearchAutoComplete>(androidx.appcompat.R.id.search_src_text).apply {
                    isSaveEnabled = false
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                    if (settings.privateMode) imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
                item.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
                    override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                        expanded = true
                        return true
                    }

                    override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            expanded = false
                            updateQuery("")
                        }
                        return true
                    }
                })
                if (expanded) {
                    item.expandActionView()
                    input.setQuery(query, false)
                    input.clearFocus()
                }
                input.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                    override fun onQueryTextChange(text: String?): Boolean {
                        if (expanded && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            updateQuery(text.orEmpty())
                        }
                        return true
                    }

                    override fun onQueryTextSubmit(text: String?): Boolean {
                        input.clearFocus()
                        hideSearchKeyboard()
                        return true
                    }
                })
            }

            override fun onMenuItemSelected(item: MenuItem): Boolean = false
        }, owner, Lifecycle.State.RESUMED)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!(requireActivity() as SettingsActivity).privateMode) {
            outState.putBoolean(SEARCH_EXPANDED, expanded)
            outState.putString(SEARCH_QUERY, query)
        }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        if (preference.fragment != null) hideSearchKeyboard()
        return super.onPreferenceTreeClick(preference)
    }

    private fun hideSearchKeyboard() {
        val root = view ?: return
        WindowCompat.getInsetsController(requireActivity().window, root).hide(WindowInsetsCompat.Type.ime())
    }

    private fun updateQuery(value: String) {
        if (query == value) return
        query = value
        applyQuery()
        if (view != null) listView.scrollToPosition(0)
    }

    private fun applyQuery() {
        val matches = settingsSearchMatcher(query)
        for ((category, entries) in sections) {
            for (entry in entries) {
                entry.isVisible = matches(listOf(entry.title, entry.summary, category.title, aliases[entry.key]))
            }
            category.isVisible = entries.any { it.isVisible }
        }
        val quickEntries = (0 until quickSettings.preferenceCount).map(quickSettings::getPreference)
        for (entry in quickEntries) {
            entry.isVisible = query.isNotBlank() && matches(listOf(entry.title, aliases[entry.key]))
        }
        quickSettings.isVisible = quickEntries.any { it.isVisible }
        empty.isVisible = !quickSettings.isVisible && sections.keys.none { it.isVisible }
    }

    private fun addQuickSetting(key: String, title: Int, target: String, drawable: Int, tone: Tone) {
        val preference = Preference(requireContext()).apply {
            this.key = key
            setTitle(title)
            setSummary(R.string.settings_general)
            fragment = GeneralSettingsFragment::class.java.name
            extras.putString(GeneralSettingsFragment.EXTRA_SETTING_KEY, target)
            isPersistent = false
        }
        quickSettings.addPreference(preference)
        headerIcon(key, drawable, tone)
    }

    override fun onResume() {
        super.onResume()
        updateDefaultBrowser()
    }

    private fun updateDefaultBrowser() {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val roles = requireContext().getSystemService(android.app.role.RoleManager::class.java)
            findPreference<Preference>("header_default_browser")?.summary =
                if (roles?.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER) == true) "当前已是默认浏览器" else null
        }
    }

    private fun headerAction(key: String, drawable: Int, tone: Tone, visible: Boolean = true, open: (Context) -> Unit) {
        val preference = findPreference<Preference>(key) ?: return
        preference.isVisible = visible
        if (!visible) return
        headerIcon(key, drawable, tone)
        preference.setOnPreferenceClickListener {
            hideSearchKeyboard()
            open(it.context)
            true
        }
    }

    private fun headerIcon(key: String, drawable: Int, tone: Tone) {
        val preference = findPreference<Preference>(key) ?: return
        val context = preference.context
        preference.icon = JianChromeStyle.badge(context, drawable, tone, preference.isEnabled, compact = false)?.apply {
            val size = bounds.width()
            setLayerSize(0, size, size)
        }
    }

    private companion object {
        const val SEARCH_EXPANDED = "settings_search_expanded"
        const val SEARCH_QUERY = "settings_search_query"
    }
}

private val settingsSearchWhitespace = Regex("[\\s\\p{Z}]+")

internal fun settingsSearchMatcher(query: String): (List<CharSequence?>) -> Boolean {
    val terms = query.split(settingsSearchWhitespace).filter(String::isNotEmpty)
    return { fields -> terms.all { term -> fields.any { it?.contains(term, ignoreCase = true) == true } } }
}
