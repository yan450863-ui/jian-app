package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.os.Bundle
import androidx.preference.Preference
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.updates.BrowserUpdateDialog
import org.mozilla.geckoview.BuildConfig

class AboutSettingsFragment : BaseSettingsFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, s: String?) {
        addPreferencesFromResource(R.xml.preferences_about)

        val packageInfo = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
        clickablePreference(
            preference = "pref_version",
            summary = packageInfo.versionName.orEmpty(),
            onClick = { }
        )

        findPreference<Preference>("pref_browser_update")?.setOnPreferenceClickListener {
            BrowserUpdateDialog.show(requireActivity())
            true
        }

        clickablePreference(
            preference = "pref_version_geckoview",
            summary = BuildConfig.MOZ_APP_VERSION + "-" + BuildConfig.MOZ_APP_BUILDID,
            onClick = { }
        )

        clickablePreference(
            preference = "pref_version_mozac",
            summary = mozilla.components.Build.VERSION + ", " + mozilla.components.Build.GIT_HASH,
            onClick = { }
        )
    }
}
