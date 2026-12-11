package com.cookiejarapps.android.smartcookieweb.updates

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun browserUpdateCheckDue(now: Long, lastCheck: Long): Boolean =
    lastCheck <= 0 || now < lastCheck || now - lastCheck >= TimeUnit.DAYS.toMillis(1)

internal object BrowserAutoUpdate {
    fun check(activity: FragmentActivity, canPrompt: () -> Boolean) {
        if (!canPrompt()) return
        val preferences = activity.getSharedPreferences("browser-update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!browserUpdateCheckDue(now, preferences.getLong("last-check", 0))) return
        preferences.edit().putLong("last-check", now).apply()
        activity.lifecycleScope.launch {
            try {
                val feed = withTimeoutOrNull(15_000) { BrowserUpdater.check() } ?: return@launch
                val installed = activity.packageManager.getPackageInfo(activity.packageName, 0)
                if (feed.versionCode > PackageInfoCompat.getLongVersionCode(installed) &&
                    feed.assetFor(Build.SUPPORTED_ABIS.toList()) != null &&
                    activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && canPrompt()) {
                    BrowserUpdateDialog.show(activity, feed)
                }
            } catch (_: IOException) {
            }
        }
    }
}
