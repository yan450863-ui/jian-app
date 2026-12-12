package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.BuildConfig
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class BrowserReadConsentActivity : AppCompatActivity() {
    private var chooser: AlertDialog? = null
    private var clickConsent: ClickConsent? = null
    private var clickUid: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setResult(RESULT_CANCELED, Intent().putExtra("status", "CANCELLED"))
        val uid = peerUid() ?: return reject("PERMISSION")
        if (intent.action != "cn.jian.ecosystem.CALL") return reject("NOT_SUPPORTED")
        if (!MultiAppAccess.enabled(this)) return reject("DISABLED")
        val capability = intent.getStringExtra("capability")
        if (capability == CLICK_CAPABILITY) return showClick(uid)
        if (capability != READ_CAPABILITY && capability != CONTROL_CAPABILITY) return reject("NOT_SUPPORTED")
        val control = capability == CONTROL_CAPABILITY
        val app = components
        val state = app.store.state
        val tabs = state.tabs.filter { EcosystemPageRead.canRead(it) && (!control || canUseTaskTab(it.id, state.selectedTabId)) }
        val labels = tabs.map { tab ->
            val origin = readableOrigin(tab.content.url).orEmpty()
            val title = cleanLabel(tab.content.title).ifBlank { origin }
            if (title == origin) origin else "$origin\n$title"
        }.toTypedArray()
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (control) R.string.jian_ecosystem_control_consent else R.string.jian_ecosystem_read_consent)
            .setNegativeButton(R.string.cancel, null)
        if (tabs.isEmpty()) {
            builder.setMessage(if (control) R.string.jian_ecosystem_no_task_tabs else R.string.jian_ecosystem_no_readable_tabs)
        } else {
            builder.setItems(labels) { _, index ->
                val displayed = tabs[index]
                val current = app.store.state.tabs.firstOrNull { it.id == displayed.id }
                if (peerUid() != uid) return@setItems reject("PERMISSION")
                if (!MultiAppAccess.enabled(this)) return@setItems reject("DISABLED")
                if (current == null || current.content.url != displayed.content.url ||
                    current.engineState.engineSession !== displayed.engineState.engineSession) return@setItems reject("BUSY")
                val token = if (control) app.ecosystemPageRead.issueControl(uid, current, app.store) else app.ecosystemPageRead.issue(uid, current)
                if (token == null) return@setItems reject("BUSY")
                setResult(RESULT_OK, Intent().putExtra(if (control) "session" else "grant", token))
                finish()
            }
        }
        chooser = builder.create().apply {
            setOnDismissListener { finish() }
            show()
        }
    }

    private fun showClick(uid: Int) {
        val token = intent.getStringExtra("actionGrant")?.takeIf(::validToken) ?: return reject("BAD_ARGS")
        val app = components
        val click = app.ecosystemPageRead.claimClick(uid, token, app.taskStore) ?: return reject("STALE")
        clickConsent = click
        clickUid = uid
        chooser = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.jian_ecosystem_click_title)
            .setMessage(getString(if (click.target.kind == "link") R.string.jian_ecosystem_click_link else R.string.jian_ecosystem_click_button,
                click.origin, click.target.label))
            .setNegativeButton(R.string.jian_ecosystem_stop, null)
            .setPositiveButton(R.string.jian_ecosystem_click_confirm) { _, _ ->
                if (peerUid() != uid) return@setPositiveButton reject("PERMISSION")
                if (!MultiAppAccess.enabled(this)) return@setPositiveButton reject("DISABLED")
                clickConsent = null
                setResult(RESULT_CANCELED, Intent().putExtra("status", "UNKNOWN"))
                lifecycleScope.launch {
                    val status = app.ecosystemPageRead.confirmClick(uid, click, app.taskStore)
                    setResult(if (status == "OK") RESULT_OK else RESULT_CANCELED, Intent().putExtra("status", status))
                    finish()
                }
            }
            .create().apply {
                setOnDismissListener { if (clickConsent != null) finish() }
                show()
                getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
            }
    }

    override fun onStop() {
        val click = clickConsent
        val uid = clickUid
        if (click != null && uid != null) {
            components.ecosystemPageRead.revoke(uid, click.session)
            clickConsent = null
            finish()
        }
        super.onStop()
    }

    override fun onDestroy() {
        chooser?.setOnDismissListener(null)
        chooser?.dismiss()
        super.onDestroy()
    }

    private fun peerUid(): Int? = try {
        if (!BuildConfig.JIAN_ECOSYSTEM || callingPackage != DOT_PACKAGE) null
        else packageManager.getPackageUid(DOT_PACKAGE, 0).takeIf { packageManager.isBridgePeer(packageName, it) }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun reject(status: String) {
        setResult(RESULT_CANCELED, Intent().putExtra("status", status))
        finish()
    }
}
