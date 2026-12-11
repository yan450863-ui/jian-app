package com.cookiejarapps.android.smartcookieweb.updates

import android.app.Dialog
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
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class BrowserUpdateDialog : DialogFragment() {
    private var offered: BrowserUpdateFeed? = null
    private var verifiedApk: File? = null
    private var operation: Job? = null
    private var started = false
    private val allowInstall = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (isAdded && requireContext().packageManager.canRequestPackageInstalls()) openInstaller()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.jian_update_check)
        .setMessage(R.string.jian_update_checking)
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(R.string.jian_update_github) { _, _ ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(offered?.releaseUrl ?: BrowserUpdateFeed.RELEASES_URL)))
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        .setPositiveButton(R.string.jian_update_download, null)
        .create()

    override fun onStart() {
        super.onStart()
        if (started) return
        started = true
        state(getString(R.string.jian_update_check), getString(R.string.jian_update_checking))
        val feed = offered
        if (feed != null) available(feed) else check()
    }

    private fun check() {
        operation = lifecycleScope.launch {
            try {
                val feed = BrowserUpdater.check()
                val info = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
                when {
                    feed == null -> state(getString(R.string.jian_update_check), getString(R.string.jian_update_no_feed))
                    feed.versionCode <= PackageInfoCompat.getLongVersionCode(info) ->
                        state(getString(R.string.jian_update_check), getString(R.string.jian_update_latest))
                    else -> available(feed)
                }
            } catch (_: IOException) {
                state(getString(R.string.jian_update_check), getString(R.string.jian_update_check_failed))
            }
        }
    }

    private fun available(feed: BrowserUpdateFeed) {
        offered = feed
        val asset = feed.assetFor(Build.SUPPORTED_ABIS.toList())
        if (asset == null) {
            state(getString(R.string.jian_update_found, feed.versionName), getString(R.string.jian_update_no_abi))
            return
        }
        state(getString(R.string.jian_update_found, feed.versionName),
            getString(R.string.jian_update_size, Formatter.formatShortFileSize(requireContext(), asset.size)),
            R.string.jian_update_download) { download(feed, asset) }
    }

    private fun download(feed: BrowserUpdateFeed, asset: BrowserUpdateFeed.Asset) {
        state(getString(R.string.jian_update_found, feed.versionName), getString(R.string.jian_update_downloading))
        val context = requireContext().applicationContext
        operation = lifecycleScope.launch {
            try {
                verifiedApk = BrowserUpdater.download(context, feed, asset)
                state(getString(R.string.jian_update_ready, feed.versionName), null, R.string.jian_update_install, ::requestInstall)
            } catch (_: BrowserUpdater.InvalidApk) {
                state(getString(R.string.jian_update_check), getString(R.string.jian_update_invalid_apk))
            } catch (_: IOException) {
                state(getString(R.string.jian_update_check), getString(R.string.jian_update_download_failed),
                    R.string.jian_update_download) { download(feed, asset) }
            }
        }
    }

    private fun requestInstall() {
        if (requireContext().packageManager.canRequestPackageInstalls()) {
            openInstaller()
            return
        }
        state(getString(R.string.jian_update_install), getString(R.string.jian_update_allow_install),
            R.string.jian_update_install, ::requestInstall)
        try {
            allowInstall.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", requireContext().packageName, null)))
        } catch (_: ActivityNotFoundException) {
            installFailed()
        } catch (_: SecurityException) {
            installFailed()
        }
    }

    private fun openInstaller() {
        val apk = verifiedApk?.takeIf(File::isFile) ?: return
        try {
            startActivity(BrowserUpdater.installIntent(requireContext(), apk))
        } catch (_: ActivityNotFoundException) {
            installFailed()
        } catch (_: SecurityException) {
            installFailed()
        }
    }

    private fun installFailed() = state(getString(R.string.jian_update_install),
        getString(R.string.jian_update_install_failed), R.string.jian_update_install, ::requestInstall)

    private fun state(title: String, message: String?, button: Int? = null, action: (() -> Unit)? = null) {
        val alert = dialog as? AlertDialog ?: return
        alert.setTitle(title)
        alert.setMessage(message)
        alert.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            visibility = if (button == null) android.view.View.GONE else android.view.View.VISIBLE
            if (button != null) setText(button)
            setOnClickListener { action?.invoke() }
        }
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        operation?.cancel()
        super.onDismiss(dialog)
    }

    companion object {
        private const val TAG = "jian-browser-update"

        fun show(activity: FragmentActivity, feed: BrowserUpdateFeed? = null) {
            val fragments = activity.supportFragmentManager
            if (!activity.isFinishing && !fragments.isStateSaved && fragments.findFragmentByTag(TAG) == null) {
                BrowserUpdateDialog().apply { offered = feed }.showNow(fragments, TAG)
            }
        }
    }
}
