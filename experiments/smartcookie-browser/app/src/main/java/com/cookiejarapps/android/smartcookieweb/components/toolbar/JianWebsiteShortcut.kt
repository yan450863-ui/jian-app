// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.Intent
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppActivity
import com.cookiejarapps.android.smartcookieweb.browser.JianWebAppUrl
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState

internal object JianWebsiteShortcut {
    private const val MAX_NAME_LENGTH = 80
    private var installing = false

    fun canAdd(tab: TabSessionState): Boolean {
        if (tab.content.private || tab.content.loading || tab.readerState.active) return false
        val uri = Uri.parse(tab.content.url)
        return (uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
    }

    fun show(activity: BrowserActivity, item: ToolbarMenu.Item.AddToHomeScreen, selected: () -> TabSessionState?) {
        fun currentPage() = selected()?.takeIf { it.id == item.tabId && it.content.url == item.url && canAdd(it) }
        val tab = currentPage() ?: return
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(activity)) return

        val input = TextInputEditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(MAX_NAME_LENGTH))
            setSingleLine(true)
            minimumHeight = JianChromeStyle.dp(activity, 52)
            setText(tab.content.title.replace('\n', ' ').replace('\r', ' ').trim()
                .ifBlank { Uri.parse(item.url).host.orEmpty() })
        }
        val field = TextInputLayout(activity).apply {
            hint = activity.getString(R.string.jian_shortcut_name)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val frame = FrameLayout(activity).apply {
            val inset = JianChromeStyle.dp(activity, 24)
            setPadding(inset, JianChromeStyle.dp(activity, 8), inset, 0)
            addView(field, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.jian_browser_homescreen)
            .setView(frame)
            .setNegativeButton(R.string.jian_shortcut_cancel, null)
            .setPositiveButton(R.string.jian_shortcut_add, null)
            .show()
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val label = input.text?.toString()?.trim().orEmpty()
            if (label.isBlank()) {
                field.error = activity.getString(R.string.jian_shortcut_name_required)
                input.requestFocus()
                return@setOnClickListener
            }
            val page = currentPage()
            dialog.dismiss()
            if (page == null) return@setOnClickListener
            activity.lifecycleScope.launch {
                val accepted = try {
                    // A basic shortcut keeps this exact page, even when it has an installable manifest.
                    val shortcut = activity.components.webAppShortcutManager.buildBasicShortcut(activity, page, label)
                    if (activity.isFinishing || activity.isDestroyed || currentPage() == null) return@launch
                    ShortcutManagerCompat.requestPinShortcut(activity, shortcut, null)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (!accepted && !activity.isFinishing && !activity.isDestroyed) {
                    Snackbar.make(activity.binding.root, R.string.jian_shortcut_failed, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    fun install(activity: BrowserActivity, item: ToolbarMenu.Item.InstallWebsite, selected: () -> TabSessionState?) {
        fun currentManifest() = selected()?.takeIf { it.id == item.tabId && it.content.url == item.url }
            ?.let(JianWebAppUrl::installable)
        val manifest = currentManifest() ?: return
        if (installing || !ShortcutManagerCompat.isRequestPinShortcutSupported(activity)) return
        installing = true
        activity.lifecycleScope.launch {
            try {
                val base = activity.components.webAppShortcutManager.buildWebAppShortcut(activity, manifest)
                if (activity.isFinishing || activity.isDestroyed || currentManifest() != manifest) return@launch
                val launch = Intent(activity, JianWebAppActivity::class.java)
                    .setAction(JianWebAppActivity.ACTION_OPEN)
                    .setData(Uri.parse(manifest.startUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                val installed = ShortcutInfoCompat.Builder(activity, base?.id ?: manifest.startUrl)
                    .setShortLabel(base?.shortLabel ?: manifest.name)
                    .setIntent(launch)
                    .setIcon(base?.icon ?: IconCompat.createWithResource(activity, R.drawable.jian_browser_launcher))
                    .build()
                if (!ShortcutManagerCompat.requestPinShortcut(activity, installed, null)) {
                    Snackbar.make(activity.binding.root, R.string.jian_shortcut_failed, Snackbar.LENGTH_LONG).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Snackbar.make(activity.binding.root, R.string.jian_shortcut_failed, Snackbar.LENGTH_LONG).show()
                }
            } finally {
                installing = false
            }
        }
    }
}
