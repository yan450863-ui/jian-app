package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.updates.BrowserUpdateFeed
import com.cookiejarapps.android.smartcookieweb.updates.BrowserUpdater
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.mozilla.geckoview.BuildConfig
import java.io.File
import java.io.IOException


class AboutSettingsFragment : BaseSettingsFragment() {
    private var updateDialog: AlertDialog? = null
    private var verifiedApk: File? = null
    private val allowInstall = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (view != null && requireContext().packageManager.canRequestPackageInstalls()) openInstaller()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, s: String?) {
        addPreferencesFromResource(R.xml.preferences_about)

        val packageInfo =
            requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)

        clickablePreference(
            preference = "pref_version",
            summary = packageInfo.versionName.orEmpty(),
            onClick = { }
        )

        findPreference<Preference>("pref_browser_update")?.setOnPreferenceClickListener { row ->
            if (verifiedApk?.isFile == true) requestInstall(row)
            else checkForUpdate(row, PackageInfoCompat.getLongVersionCode(packageInfo))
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

    private fun checkForUpdate(row: Preference, installedCode: Long) {
        verifiedApk = null
        row.setTitle(R.string.jian_update_check)
        row.setSummary(R.string.jian_update_checking)
        row.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val feed = BrowserUpdater.check()
                val asset = feed?.assetFor(Build.SUPPORTED_ABIS.toList())
                when {
                    feed == null -> row.setSummary(R.string.jian_update_no_feed)
                    feed.versionCode <= installedCode -> row.setSummary(R.string.jian_update_latest)
                    asset == null -> row.setSummary(R.string.jian_update_no_abi)
                    else -> showAvailableUpdate(row, feed, asset)
                }
            } catch (_: IOException) {
                row.setSummary(R.string.jian_update_check_failed)
            } finally {
                row.isEnabled = true
            }
        }
    }

    private fun showAvailableUpdate(row: Preference, feed: BrowserUpdateFeed, asset: BrowserUpdateFeed.Asset) {
        val context = requireContext()
        val heading = getString(R.string.jian_update_found, feed.versionName)
        row.summary = heading
        updateDialog = MaterialAlertDialogBuilder(context)
            .setTitle(heading)
            .setMessage(getString(R.string.jian_update_size, Formatter.formatShortFileSize(context, asset.size)))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.jian_update_download) { _, _ -> downloadUpdate(row, feed, asset) }
            .show()
    }

    private fun downloadUpdate(row: Preference, feed: BrowserUpdateFeed, asset: BrowserUpdateFeed.Asset) {
        val context = requireContext().applicationContext
        row.isEnabled = false
        row.setSummary(R.string.jian_update_downloading)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                verifiedApk = BrowserUpdater.download(context, feed, asset)
                row.setTitle(R.string.jian_update_install)
                row.summary = getString(R.string.jian_update_ready, feed.versionName)
            } catch (_: BrowserUpdater.InvalidApk) {
                row.setSummary(R.string.jian_update_invalid_apk)
            } catch (_: IOException) {
                row.setSummary(R.string.jian_update_download_failed)
            } finally {
                row.isEnabled = true
            }
        }
    }

    private fun requestInstall(row: Preference) {
        val context = requireContext()
        if (context.packageManager.canRequestPackageInstalls()) {
            openInstaller()
            return
        }
        row.setSummary(R.string.jian_update_allow_install)
        try {
            allowInstall.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null)))
        } catch (_: ActivityNotFoundException) {
            row.setSummary(R.string.jian_update_install_failed)
        } catch (_: SecurityException) {
            row.setSummary(R.string.jian_update_install_failed)
        }
    }

    private fun openInstaller() {
        val row = findPreference<Preference>("pref_browser_update") ?: return
        val apk = verifiedApk?.takeIf(File::isFile)
        if (apk == null) {
            row.setTitle(R.string.jian_update_check)
            row.setSummary(R.string.jian_update_download_failed)
            return
        }
        try {
            startActivity(BrowserUpdater.installIntent(requireContext(), apk))
            row.summary = null
        } catch (_: ActivityNotFoundException) {
            row.setSummary(R.string.jian_update_install_failed)
        } catch (_: SecurityException) {
            row.setSummary(R.string.jian_update_install_failed)
        }
    }

    override fun onDestroyView() {
        updateDialog?.dismiss()
        updateDialog = null
        super.onDestroyView()
    }
}
