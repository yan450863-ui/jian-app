package com.cookiejarapps.android.smartcookieweb.ssl

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import mozilla.components.browser.state.state.SecurityInfo
import mozilla.components.browser.state.state.SessionState

internal fun Context.showSslDialog(session: SessionState): AlertDialog {
    val content = session.content
    val securityInfo = content.securityInfo
    val connection = SiteConnection.forPage(
        content.url,
        securityInfo.host,
        secure = when (securityInfo) {
            is SecurityInfo.Secure -> true
            is SecurityInfo.Insecure -> false
            SecurityInfo.Unknown -> null
        },
        loading = content.loading,
    )
    val status = when (connection.status) {
        SiteConnection.Status.VERIFIED -> R.string.jian_connection_verified
        SiteConnection.Status.UNENCRYPTED -> R.string.jian_connection_unencrypted
        SiteConnection.Status.UNVERIFIED -> R.string.jian_connection_unverified
        SiteConnection.Status.UNKNOWN -> R.string.jian_connection_unknown
        SiteConnection.Status.NOT_APPLICABLE -> R.string.jian_connection_local
    }
    val verified = connection.status == SiteConnection.Status.VERIFIED
    val issuer = securityInfo.issuer.takeIf { verified && it.isNotBlank() }

    val details = LayoutInflater.from(this).inflate(R.layout.dialog_ssl_info, null, false).apply {
        findViewById<TextView>(R.id.site_connection_status).setText(status)
        findViewById<View>(R.id.site_certificate_details).visibility = if (issuer == null) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.ssl_layout_issue_by).text = issuer
    }

    return MaterialAlertDialogBuilder(this)
        .setIcon(if (verified) R.drawable.ic_baseline_lock else R.drawable.ic_baseline_lock_open)
        .setTitle(connection.host ?: getString(R.string.jian_site_information))
        .setPositiveButton(R.string.mozac_feature_prompts_ok, null)
        .setView(details)
        .show()
}
