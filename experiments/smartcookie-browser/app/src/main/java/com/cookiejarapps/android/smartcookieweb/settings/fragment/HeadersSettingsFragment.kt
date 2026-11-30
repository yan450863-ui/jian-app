package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle.Tone

class SettingsFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_headers, rootKey)
        headerIcon("header_general", R.drawable.ic_settings_general, Tone.System)
        headerIcon("header_customization", R.drawable.ic_settings_customize, Tone.Reading)
        headerIcon("header_privacy", R.drawable.ic_settings_shield, Tone.Private)
        headerIcon("header_backup", R.drawable.ic_settings_import_export, Tone.Library)
        headerIcon("header_advanced", R.drawable.ic_settings_advanced, Tone.System)
        headerIcon("header_about", R.drawable.ic_settings_about, Tone.Reading)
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
