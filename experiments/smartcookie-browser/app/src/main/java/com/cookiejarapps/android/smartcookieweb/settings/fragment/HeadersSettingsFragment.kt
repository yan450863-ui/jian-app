package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.addons.JianAddon
import com.cookiejarapps.android.smartcookieweb.addons.JianScriptTools
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle.Tone
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity
import com.cookiejarapps.android.smartcookieweb.history.HistoryActivity
import com.cookiejarapps.android.smartcookieweb.offline.OfflineLibraryActivity
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity

class SettingsFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_headers, rootKey)
        val settings = requireActivity() as SettingsActivity
        val privateMode = settings.privateMode
        headerIcon("header_general", R.drawable.ic_settings_general, Tone.System)
        headerIcon("header_customization", R.drawable.ic_settings_customize, Tone.Reading)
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
            HistoryActivity.openFromSettings(it)
        }
        headerAction("header_bookmarks", R.drawable.jian_chrome_bookmark, Tone.Library, !privateMode) {
            settings.showBookmarks()
        }
        headerAction("header_offline", R.drawable.jian_chrome_archive, Tone.Library, !privateMode) {
            it.startActivity(Intent(it, OfflineLibraryActivity::class.java))
        }
        headerIcon("header_backup", R.drawable.ic_settings_import_export, Tone.Library)
        headerIcon("header_advanced", R.drawable.ic_settings_advanced, Tone.System)
        headerIcon("header_about", R.drawable.ic_settings_about, Tone.Reading)
    }

    private fun headerAction(key: String, drawable: Int, tone: Tone, visible: Boolean = true, open: (Context) -> Unit) {
        val preference = findPreference<Preference>(key) ?: return
        preference.isVisible = visible
        if (!visible) return
        headerIcon(key, drawable, tone)
        preference.setOnPreferenceClickListener {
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
}
