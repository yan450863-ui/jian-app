// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.text.format.Formatter
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.content.DownloadState

internal class JianDownloadPrompt(
    private val activity: FragmentActivity,
    private val anchor: View,
    private val current: () -> SessionState?,
) {
    private var dialog: AlertDialog? = null

    fun show(download: DownloadState, accept: (DownloadState) -> Unit, cancel: () -> Unit) {
        val source = current() ?: return
        if (source.content.download?.id != download.id || !anchor.isAttachedToWindow || activity.isFinishing) return
        dismiss()
        fun valid(): Boolean = current()?.let {
            it.id == source.id && it.content.url == source.content.url && it.content.private == source.content.private &&
                it.content.download?.id == download.id
        } == true

        val privateMode = download.private || source.content.private
        val eligible = JianDownloadHandoff.publicUrl(download.url, privateMode) != null &&
            JianDownloadHandoff.isAvailable(activity)
        val name = download.fileName?.filterNot { it.isISOControl() }?.take(220)?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.jian_downloads_unnamed)
        val size = download.contentLength?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(activity, it) }
        val details = listOfNotNull(name, size).joinToString("\n")
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.jian_download_confirm_title)
            .setMessage(details)
            .setNegativeButton(R.string.jian_download_confirm_cancel) { _, _ -> if (valid()) cancel() }
            .setPositiveButton(R.string.jian_download_confirm_local) { _, _ -> if (valid()) accept(download) }
        if (eligible) builder.setNeutralButton(R.string.jian_download_confirm_host, null)
        val prompt = builder.create()
        dialog = prompt
        prompt.setOnCancelListener { if (valid()) cancel() }
        prompt.setOnDismissListener { if (dialog === prompt) dialog = null }
        prompt.show()
        if (eligible) prompt.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (!valid()) { prompt.dismiss(); return@setOnClickListener }
            if (JianDownloadHandoff.launch(activity, download.url, privateMode)) {
                cancel() // Release Gecko's pending response; only the host may start this transfer now.
                prompt.dismiss()
            } else {
                Snackbar.make(anchor, R.string.jian_download_handoff_unavailable, Snackbar.LENGTH_LONG).show()
                prompt.findViewById<android.widget.TextView>(android.R.id.message)?.text =
                    "$details\n${activity.getString(R.string.jian_download_handoff_unavailable)}"
            }
        }
    }

    fun dismiss() {
        val previous = dialog
        dialog = null
        previous?.dismiss()
    }
}
