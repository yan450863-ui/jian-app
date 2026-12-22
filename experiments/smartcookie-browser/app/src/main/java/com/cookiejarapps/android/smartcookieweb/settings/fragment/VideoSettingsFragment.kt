package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.os.Bundle
import androidx.preference.Preference
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity

class VideoSettingsFragment : BaseSettingsFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_video, rootKey)
        findPreference<Preference>("video_downloads")?.setOnPreferenceClickListener {
            JianDownloadsActivity.open(requireContext(), false)
            true
        }
    }
}
