package com.cookiejarapps.android.smartcookieweb.ssl

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.state.SecurityInfo
import mozilla.components.browser.state.state.SessionState
import mozilla.components.support.ktx.kotlin.getOrigin
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW

internal fun SessionState?.matchesSiteInfoPage(page: SessionState): Boolean =
    this != null && id == page.id && engineState.engineSession === page.engineState.engineSession &&
        engineState.crashed == page.engineState.crashed && content.private == page.content.private &&
        content.url == page.content.url && content.loading == page.content.loading &&
        content.securityInfo == page.content.securityInfo

internal fun Context.showSslDialog(
    session: SessionState,
    controls: JianSiteControls,
    scope: CoroutineScope,
    isCurrent: () -> Boolean,
    reload: () -> Unit,
): AlertDialog {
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

    val dialog = MaterialAlertDialogBuilder(this)
        .setIcon(if (verified) R.drawable.ic_baseline_lock else R.drawable.ic_baseline_lock_open)
        .setTitle(connection.host ?: getString(R.string.jian_site_information))
        .setPositiveButton(R.string.mozac_feature_prompts_ok, null)
        .setView(details)
        .show()

    val origin = content.url.getOrigin()
    if (connection.host != null && origin != null && !content.loading &&
        !session.engineState.crashed && session.engineState.engineSession != null
    ) {
        bindSiteControls(details, dialog, session, origin, controls, scope, isCurrent, reload)
    }
    return dialog
}

private fun Context.bindSiteControls(
    details: View,
    dialog: AlertDialog,
    page: SessionState,
    origin: String,
    controls: JianSiteControls,
    scope: CoroutineScope,
    isCurrent: () -> Boolean,
    reload: () -> Unit,
) {
    val trackingSwitch = details.findViewById<MaterialSwitch>(R.id.site_tracking_switch)
    val trackingStatus = details.findViewById<TextView>(R.id.site_tracking_status)
    val trackingPermission = controls.trackingPermission(page)
    val trackingState = when {
        !controls.trackingEnabled -> R.string.jian_site_tracking_global_off
        trackingPermission == null -> R.string.jian_site_tracking_unavailable
        trackingPermission.value == VALUE_ALLOW -> R.string.jian_site_tracking_off
        else -> R.string.jian_site_tracking_on
    }
    if (trackingPermission != null && controls.trackingEnabled && !page.content.private) {
        trackingSwitch.isVisible = true
        trackingSwitch.isChecked = trackingState == R.string.jian_site_tracking_on
        trackingSwitch.setOnClickListener {
            if (!isCurrent() || !controls.setTracking(page, trackingPermission, trackingSwitch.isChecked)) {
                dialog.dismiss()
                return@setOnClickListener
            }
            dialog.dismiss()
            reload()
        }
    } else {
        trackingStatus.isVisible = true
        trackingStatus.text = getString(R.string.jian_site_named_state, getString(R.string.tracking_protection), getString(trackingState))
    }

    if (page.content.private) return
    details.findViewById<View>(R.id.site_permissions_section).isVisible = true
    val permissionsStatus = details.findViewById<TextView>(R.id.site_permissions_status)
    val reset = details.findViewById<View>(R.id.site_permissions_reset)
    scope.launch {
        val decisions = siteControlResult { withTimeoutOrNull(3000) { controls.decisions(origin) } }
        if (!dialog.isShowing || !isCurrent()) return@launch
        permissionsStatus.text = when {
            decisions == null -> getString(R.string.jian_site_permissions_failed)
            decisions.isEmpty() -> getString(R.string.jian_site_permissions_empty)
            else -> decisions.joinToString("\n") { (name, state) ->
                getString(R.string.jian_site_named_state, getString(name), getString(state))
            }
        }
        reset.isVisible = !decisions.isNullOrEmpty()
    }
    reset.setOnClickListener {
        if (!isCurrent()) return@setOnClickListener
        reset.isEnabled = false
        trackingSwitch.isEnabled = false
        scope.launch {
            val updated = siteControlResult { controls.resetDecisions(origin, isCurrent) }
            if (!dialog.isShowing || !isCurrent()) return@launch
            if (updated == true) {
                dialog.dismiss()
                reload()
            } else {
                permissionsStatus.setText(R.string.jian_site_reset_failed)
                reset.isEnabled = true
                trackingSwitch.isEnabled = true
            }
        }
    }
}

private suspend fun <T> siteControlResult(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
