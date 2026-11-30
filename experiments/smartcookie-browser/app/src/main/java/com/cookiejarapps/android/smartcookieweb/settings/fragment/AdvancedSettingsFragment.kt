package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.os.Bundle
import android.widget.Toast
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences

class AdvancedSettingsFragment : BaseSettingsFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.preferences_advanced)
        val preferences = UserPreferences(requireContext())

        switchPreference(getString(R.string.key_remote_debugging), preferences.remoteDebugging) { enabled ->
            preferences.remoteDebugging = enabled
            showRestartNotice()
        }
        switchPreference(getString(R.string.key_trust_third_party_certs), preferences.trustThirdPartyCerts) { enabled ->
            preferences.trustThirdPartyCerts = enabled
            showRestartNotice()
        }
        switchPreference(getString(R.string.key_prompt_external_downloader), preferences.promptExternalDownloader) { enabled ->
            preferences.promptExternalDownloader = enabled
            showRestartNotice()
        }
    }

    private fun showRestartNotice() {
        Toast.makeText(requireContext(), R.string.app_restart, Toast.LENGTH_LONG).show()
    }
}
