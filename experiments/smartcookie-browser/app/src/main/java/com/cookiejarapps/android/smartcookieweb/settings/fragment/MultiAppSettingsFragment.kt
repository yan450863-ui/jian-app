package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.BuildConfig
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ecosystem.DOT_PACKAGE
import com.cookiejarapps.android.smartcookieweb.ecosystem.JIAN_APP_PACKAGE
import com.cookiejarapps.android.smartcookieweb.ecosystem.MultiAppAccess
import com.cookiejarapps.android.smartcookieweb.ecosystem.isBridgePeer
import com.cookiejarapps.android.smartcookieweb.ecosystem.localConsent
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MultiAppSettingsFragment : Fragment() {
    private data class AppEntry(val label: Int, val packageName: String)
    private data class Card(val version: TextView, val signature: TextView, val status: TextView, val reason: TextView)
    private data class Connection(val version: String?, val signature: Int, val status: Int, val reason: Int)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        fun dp(value: Int) = JianChromeStyle.dp(context, value)
        fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun text(size: Float, color: Int = R.color.jian_browser_ink) = TextView(context).apply {
            textSize = size
            setTextColor(context.getColor(color))
        }
        fun statusLabel(status: Int) = getString(R.string.jian_multi_app_status, getString(status))
        fun button(label: Int) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(label)
            isAllCaps = false
            minimumHeight = dp(48)
        }
        val content = column().apply { setPaddingRelative(dp(16), dp(8), dp(16), dp(16)) }
        val enabled = MaterialSwitch(context).apply {
            setText(R.string.jian_multi_app_enable)
            minimumHeight = dp(48)
            isChecked = MultiAppAccess.enabled(context)
        }
        content.addView(enabled, -1, -2)
        content.addView(text(14f, R.color.jian_browser_muted).apply {
            setText(R.string.jian_multi_app_summary)
            setPaddingRelative(0, 0, 0, dp(12))
        })
        val entries = listOf(
            AppEntry(R.string.jian_multi_app_sugardot, DOT_PACKAGE),
            AppEntry(R.string.jian_multi_app_jian_app, JIAN_APP_PACKAGE),
            AppEntry(R.string.jian_multi_app_browser, context.packageName),
        )
        val cards = entries.map { entry ->
            val heading = text(18f).apply { setText(entry.label); ViewCompat.setAccessibilityHeading(this, true) }
            val card = Card(text(14f), text(14f), text(16f, R.color.jian_browser_reading_ink), text(14f, R.color.jian_browser_muted))
            content.addView(column().apply {
                background = JianChromeStyle.shape(context, context.getColor(R.color.jian_browser_system_fill), 12)
                setPaddingRelative(dp(14), dp(12), dp(14), dp(12))
                listOf(heading, card.version, card.signature, card.status, card.reason).forEach { addView(it, -1, -2) }
                card.status.text = statusLabel(R.string.jian_multi_app_checking)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            card
        }
        val check = button(R.string.jian_multi_app_check)
        val manage = button(R.string.jian_multi_app_manage)
        content.addView(check, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        content.addView(manage, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val scroll = ScrollView(context).apply { addView(content) }
        scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private var refreshJob: Job? = null
            private var permissions: androidx.appcompat.app.AlertDialog? = null

            override fun onViewAttachedToWindow(view: View) {
                fun refresh() {
                    refreshJob?.cancel()
                    val allowed = MultiAppAccess.enabled(context)
                    val app = context.components
                    val uid = runCatching { context.packageManager.getPackageUid(DOT_PACKAGE, 0) }.getOrNull()
                    val authorized = uid != null && app.ecosystemPageRead.hasAuthorization(uid, app.store)
                    check.isEnabled = false
                    cards.forEach { it.status.text = statusLabel(R.string.jian_multi_app_checking) }
                    refreshJob = viewLifecycleOwner.lifecycleScope.launch {
                        val connections = withContext(Dispatchers.IO) {
                            entries.map { connection(context, it.packageName, allowed, authorized) }
                        }
                        cards.zip(connections).forEach { (card, connection) ->
                            card.version.text = getString(R.string.jian_multi_app_version,
                                connection.version ?: getString(R.string.jian_multi_app_unknown))
                            card.signature.text = getString(R.string.jian_multi_app_signature, getString(connection.signature))
                            card.status.text = statusLabel(connection.status)
                            card.reason.setText(connection.reason)
                        }
                        check.isEnabled = true
                    }
                }
                enabled.setOnCheckedChangeListener { _, checked ->
                    MultiAppAccess.setEnabled(context, checked)
                    refresh()
                }
                check.setOnClickListener { refresh() }
                manage.setOnClickListener {
                    if (permissions?.isShowing == true) return@setOnClickListener
                    permissions = MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.jian_multi_app_manage)
                        .setMessage(R.string.jian_multi_app_permissions)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.jian_multi_app_revoke) { _, _ ->
                            localConsent.clear()
                            context.components.ecosystemPageRead.clearAuthorizations()
                            refresh()
                        }.show()
                }
                refresh()
            }

            override fun onViewDetachedFromWindow(view: View) {
                refreshJob?.cancel()
                permissions?.dismiss()
            }
        })
        return scroll
    }

    private fun connection(context: Context, peer: String, enabled: Boolean, authorized: Boolean): Connection {
        val manager = context.packageManager
        val self = peer == context.packageName
        @Suppress("DEPRECATION")
        val info = try { manager.getPackageInfo(peer, 0) } catch (_: PackageManager.NameNotFoundException) { null }
        val sameSignature = info != null && manager.checkSignatures(context.packageName, peer) == PackageManager.SIGNATURE_MATCH
        val signature = when {
            info == null -> R.string.jian_multi_app_unknown
            self -> R.string.jian_multi_app_self_signature
            sameSignature -> R.string.jian_multi_app_same_signature
            else -> R.string.jian_multi_app_mismatch
        }
        fun state(status: Int, reason: Int) = Connection(info?.versionName, signature, status, reason)
        if (!enabled) return state(R.string.jian_multi_app_disabled, R.string.jian_multi_app_next_enable)
        if (info == null) return state(R.string.jian_multi_app_not_installed, R.string.jian_multi_app_next_install)
        if (!sameSignature) return state(R.string.jian_multi_app_mismatch, R.string.jian_multi_app_next_signature)
        if (self) return if (BuildConfig.JIAN_ECOSYSTEM) state(R.string.jian_multi_app_ready, R.string.jian_multi_app_self_ready)
            else state(R.string.jian_multi_app_failed, R.string.jian_multi_app_self_unavailable)
        val authority = "$peer.multiapp"
        val remote = runCatching {
            if (manager.resolveContentProvider(authority, 0)?.packageName != peer) null
            else context.contentResolver.call(Uri.parse("content://$authority"), "status", null, null)
        }.getOrNull()
        if (remote == null || remote.getInt("schemaVersion") != 1 || remote.getString("packageName") != peer ||
            !remote.containsKey("enabled")) return state(R.string.jian_multi_app_failed, R.string.jian_multi_app_next_update)
        if (!remote.getBoolean("enabled")) return state(R.string.jian_multi_app_disabled, R.string.jian_multi_app_next_peer_enable)
        if (peer == DOT_PACKAGE) {
            val uid = info.applicationInfo?.uid
            if (!BuildConfig.JIAN_ECOSYSTEM || uid == null || !manager.isBridgePeer(context.packageName, uid) ||
                manager.checkPermission("${context.packageName}.permission.BROWSER_BRIDGE", peer) != PackageManager.PERMISSION_GRANTED
            ) return state(R.string.jian_multi_app_failed, R.string.jian_multi_app_next_update)
            if (!authorized) return state(R.string.jian_multi_app_pending, R.string.jian_multi_app_next_authorize)
            return state(R.string.jian_multi_app_ready, R.string.jian_multi_app_task_ready)
        }
        return if (JianDownloadHandoff.hasCompatiblePeer(context)) state(R.string.jian_multi_app_ready, R.string.jian_multi_app_download_ready)
            else state(R.string.jian_multi_app_failed, R.string.jian_multi_app_next_update)
    }
}
