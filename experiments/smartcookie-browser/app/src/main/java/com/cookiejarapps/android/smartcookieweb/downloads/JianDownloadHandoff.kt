// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.cookiejarapps.android.smartcookieweb.BuildConfig
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ecosystem.JIAN_APP_PACKAGE
import com.cookiejarapps.android.smartcookieweb.ecosystem.MultiAppAccess
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

internal object JianDownloadHandoff {
    private const val HOST = JIAN_APP_PACKAGE
    private val target by lazy { ComponentName(HOST, "cn.jianapp.DownloadShareActivity") }
    private val hostCertificate = "4E60EAF9EB73A1AED7AD56E9CC407DE7916C2DC527722C39B66C1314F24ADEAA"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun publicUrl(url: String, privateMode: Boolean): String? {
        if (privateMode || url.length !in 1..32768) return null
        val parsed = try { URI(url) } catch (_: URISyntaxException) { return null }
        if (!(parsed.scheme.equals("http", true) || parsed.scheme.equals("https", true)) ||
            parsed.host.isNullOrEmpty() || parsed.rawUserInfo != null || parsed.port > 65535) return null
        // A fragment is browser-only. Preserve the query and the raw path exactly.
        return url.substringBefore('#')
    }

    fun hasHlsExtension(uri: Uri): Boolean = uri.path?.endsWith(".m3u8", ignoreCase = true) == true

    @Suppress("DEPRECATION")
    fun hasCompatiblePeer(context: Context): Boolean = try {
        val pm = context.packageManager
        val signed = if (BuildConfig.JIAN_ECOSYSTEM) {
            pm.checkSignatures(context.packageName, HOST) == PackageManager.SIGNATURE_MATCH
        } else if (Build.VERSION.SDK_INT >= 28) {
            pm.hasSigningCertificate(HOST, hostCertificate, PackageManager.CERT_INPUT_SHA256)
        } else {
            pm.getPackageInfo(HOST, PackageManager.GET_SIGNATURES).signatures?.singleOrNull()?.let {
                MessageDigest.isEqual(hostCertificate, MessageDigest.getInstance("SHA-256").digest(it.toByteArray()))
            } == true
        }
        val activity = pm.getActivityInfo(target, 0)
        signed && activity.exported && activity.enabled && activity.applicationInfo.enabled
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun isAvailable(context: Context): Boolean = MultiAppAccess.enabled(context) && hasCompatiblePeer(context)

    fun launch(context: Context, link: String, privateMode: Boolean, fileName: String? = null,
        contentType: String? = null, referrerUrl: String? = null): Boolean {
        val url = publicUrl(link, privateMode) ?: return false
        if (!isAvailable(context)) return false
        try {
            val intent = Intent(Intent.ACTION_VIEW).setComponent(target)
                .setDataAndType(Uri.parse(url), contentType)
            fileName?.let(DownloadNames::valid)?.let { intent.putExtra(Intent.EXTRA_TITLE, it) }
            referrerUrl?.let { publicUrl(it, false) }?.let {
                intent.putExtra(Intent.EXTRA_REFERRER, Uri.parse(it))
            }
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return false
        } catch (_: SecurityException) {
            return false
        }
        Toast.makeText(context.applicationContext, R.string.jian_download_handoff_sent, Toast.LENGTH_SHORT).show()
        return true
    }
}
