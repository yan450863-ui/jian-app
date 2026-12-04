package com.cookiejarapps.android.smartcookieweb.ssl

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.doOnDetach
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.state.SecurityInfo
import mozilla.components.browser.state.state.SessionState
import mozilla.components.support.ktx.kotlin.getOrigin
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
import com.google.android.material.R as MaterialResources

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
        val statusView = findViewById<TextView>(R.id.site_connection_status)
        statusView.setText(status)
        styleConnectionStatus(statusView, connection.status)
        findViewById<View>(R.id.site_certificate_details).isVisible = issuer != null
        findViewById<TextView>(R.id.ssl_layout_issue_by).text = issuer
    }

    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(connection.host ?: getString(R.string.jian_site_information))
        .setPositiveButton(R.string.mozac_feature_prompts_ok, null)
        .setView(details)
        .create()
    if (content.private) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.show()

    val origin = content.url.getOrigin()
    if (connection.host != null && origin != null && !content.loading &&
        !session.engineState.crashed && session.engineState.engineSession != null
    ) {
        bindSiteControls(details, dialog, session, origin, controls, scope, isCurrent, reload)
    }
    return dialog
}

private fun Context.styleConnectionStatus(view: TextView, status: SiteConnection.Status) {
    val (icon, fill, ink) = when (status) {
        SiteConnection.Status.VERIFIED -> Triple(
            R.drawable.ic_baseline_lock,
            getColor(R.color.jian_browser_reading_fill),
            getColor(R.color.jian_browser_reading_ink),
        )
        SiteConnection.Status.UNENCRYPTED, SiteConnection.Status.UNVERIFIED -> Triple(
            R.drawable.ic_baseline_lock_open,
            MaterialColors.getColor(view, MaterialResources.attr.colorErrorContainer, getColor(R.color.jian_browser_library_fill)),
            MaterialColors.getColor(view, MaterialResources.attr.colorOnErrorContainer, getColor(R.color.jian_browser_library_ink)),
        )
        SiteConnection.Status.UNKNOWN, SiteConnection.Status.NOT_APPLICABLE -> Triple(
            R.drawable.mozac_ic_site_info,
            getColor(R.color.jian_browser_system_fill),
            getColor(R.color.jian_browser_system_ink),
        )
    }
    view.background = JianChromeStyle.shape(this, fill, 12)
    view.setTextColor(ink)
    view.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
    view.compoundDrawableTintList = ColorStateList.valueOf(ink)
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
    details.findViewById<View>(R.id.site_tracking_section).isVisible = true
    val trackingPermission = controls.trackingPermission(page)
    val trackingState = when {
        !controls.trackingEnabled -> R.string.jian_site_tracking_global_off
        trackingPermission == null -> R.string.jian_site_tracking_unavailable
        trackingPermission.value == VALUE_ALLOW -> R.string.jian_site_tracking_off
        else -> R.string.jian_site_tracking_on
    }
    if (trackingPermission != null && controls.trackingEnabled && !page.content.private) {
        trackingSwitch.isVisible = true
        val enabled = trackingState == R.string.jian_site_tracking_on
        trackingSwitch.isChecked = enabled
        trackingStatus.setText(trackingState)
        ViewCompat.setStateDescription(trackingSwitch, getText(trackingState))
        trackingSwitch.setOnClickListener {
            if (!isCurrent()) {
                dialog.dismiss()
                return@setOnClickListener
            }
            if (!controls.setTracking(page, trackingPermission, trackingSwitch.isChecked)) {
                trackingSwitch.isChecked = enabled
                trackingStatus.setText(R.string.jian_site_tracking_change_failed)
                return@setOnClickListener
            }
            dialog.dismiss()
            reload()
        }
    } else {
        trackingStatus.text = getString(R.string.jian_site_named_state, getString(R.string.tracking_protection), getString(trackingState))
    }

    if (page.content.private) return
    bindSiteData(details, dialog, page, controls, scope, isCurrent, reload)
    details.findViewById<View>(R.id.site_permissions_section).isVisible = true
    val permissionsStatus = details.findViewById<TextView>(R.id.site_permissions_status)
    val rows = details.findViewById<LinearLayout>(R.id.site_permissions_rows)
    val action = details.findViewById<MaterialButton>(R.id.site_permissions_action)
    ViewCompat.setAccessibilityHeading(details.findViewById(R.id.site_permissions_heading), true)

    fun showStatus(resource: Int) {
        permissionsStatus.setText(resource)
        permissionsStatus.isVisible = true
    }

    fun resetPermissions() {
        if (!isCurrent()) return
        action.isEnabled = false
        trackingSwitch.isEnabled = false
        showStatus(R.string.jian_site_permissions_resetting)
        scope.launch {
            val updated = siteControlResult { controls.resetDecisions(origin, isCurrent) }
            if (!dialog.isShowing || !isCurrent()) return@launch
            if (updated == true) {
                dialog.dismiss()
                reload()
            } else {
                showStatus(R.string.jian_site_reset_failed)
                action.isEnabled = true
                trackingSwitch.isEnabled = true
            }
        }
    }

    fun loadPermissions() {
        if (!isCurrent()) return
        action.isEnabled = false
        showStatus(R.string.jian_site_permissions_loading)
        scope.launch {
            val decisions = siteControlResult { withTimeoutOrNull(3000) { controls.decisions(origin) } }
            if (!dialog.isShowing || !isCurrent()) return@launch
            when {
                decisions == null -> {
                    showStatus(R.string.jian_site_permissions_failed)
                    action.setText(R.string.jian_site_permissions_retry)
                    action.setOnClickListener { loadPermissions() }
                    action.isVisible = true
                }
                decisions.isEmpty() -> {
                    showStatus(R.string.jian_site_permissions_empty)
                    action.isVisible = false
                }
                else -> {
                    permissionsStatus.isVisible = false
                    val inflater = LayoutInflater.from(this@bindSiteControls)
                    decisions.forEach { (name, state) ->
                        val row = inflater.inflate(R.layout.jian_site_permission_row, rows, false)
                        row.findViewById<TextView>(R.id.site_permission_name).setText(name)
                        row.findViewById<TextView>(R.id.site_permission_decision).setText(state)
                        row.contentDescription = getString(R.string.jian_site_named_state, getString(name), getString(state))
                        rows.addView(row)
                    }
                    action.setText(R.string.jian_site_reset_permissions)
                    action.setOnClickListener { resetPermissions() }
                    action.isVisible = true
                }
            }
            action.isEnabled = true
        }
    }

    loadPermissions()
}

private fun Context.bindSiteData(
    details: View,
    dialog: AlertDialog,
    page: SessionState,
    controls: JianSiteControls,
    scope: CoroutineScope,
    isCurrent: () -> Boolean,
    reload: () -> Unit,
) {
    val action = details.findViewById<MaterialButton>(R.id.site_data_clear)
    val status = details.findViewById<TextView>(R.id.site_data_status)
    scope.launch {
        val domain = siteControlResult { controls.siteDataDomain(page) } ?: return@launch
        if (!dialog.isShowing || !isCurrent()) return@launch
        action.isVisible = true
        action.setOnClickListener {
            if (!dialog.isShowing || !isCurrent()) return@setOnClickListener
            val confirmation = MaterialAlertDialogBuilder(this@bindSiteData)
                .setTitle(R.string.jian_site_data_clear)
                .setMessage(getString(R.string.jian_site_data_confirm, domain))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear) { _, _ ->
                    if (!dialog.isShowing || !isCurrent()) return@setPositiveButton
                    action.isEnabled = false
                    status.setText(R.string.jian_site_data_clearing)
                    status.isVisible = true
                    scope.launch clearData@{
                        val cleared = siteControlResult { controls.clearSiteData(domain) } != null
                        if (!dialog.isShowing || !isCurrent()) return@clearData
                        if (cleared) {
                            reload()
                            dialog.dismiss()
                        } else {
                            status.setText(R.string.jian_login_data_cleanup_unconfirmed)
                            action.isEnabled = true
                        }
                    }
                }
                .show()
            dialog.window?.decorView?.doOnDetach { confirmation.dismiss() }
        }
    }
}

