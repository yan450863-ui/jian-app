// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.DialogJianDownloadPromptBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
        fun valid(): Boolean = anchor.isAttachedToWindow && !activity.isFinishing && current()?.let {
            it.id == source.id && it.content.url == source.content.url && it.content.private == source.content.private &&
                it.content.download?.id == download.id
        } == true

        val privateMode = download.private || source.content.private
        val eligible = JianDownloadHandoff.publicUrl(download.url, privateMode) != null &&
            JianDownloadHandoff.isAvailable(activity)
        val name = download.fileName?.filterNot { it.isISOControl() }?.take(220)?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.jian_downloads_unnamed)
        val size = download.contentLength?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(activity, it) }
        val sourceLabel = downloadSourceHost(download.url)?.let { host ->
            val displayHost = BidiFormatter.getInstance().unicodeWrap(host, TextDirectionHeuristicsCompat.LTR)
            activity.getString(R.string.jian_download_confirm_source, displayHost)
        }
        val details = listOfNotNull(sourceLabel, size).joinToString(" · ")
        val builder = MaterialAlertDialogBuilder(activity)
        val content = DialogJianDownloadPromptBinding.inflate(LayoutInflater.from(builder.context))
        content.downloadPromptName.text = name
        content.downloadPromptDetails.text = details
        content.downloadPromptDetails.isVisible = details.isNotEmpty()
        content.downloadPromptHost.isVisible = eligible
        val prompt = builder
            .setTitle(if (privateMode) R.string.jian_downloads_private else R.string.jian_download_confirm_title)
            .setView(content.root)
            .setNegativeButton(R.string.jian_download_confirm_cancel) { _, _ -> if (valid()) cancel() }
            .create()
        if (privateMode) prompt.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog = prompt
        prompt.setOnCancelListener { if (valid()) cancel() }
        prompt.setOnDismissListener { if (dialog === prompt) dialog = null }
        content.downloadPromptLocal.setOnClickListener {
            if (!prompt.isShowing) return@setOnClickListener
            if (valid()) accept(download)
            prompt.dismiss()
        }
        content.downloadPromptHost.setOnClickListener {
            if (!prompt.isShowing) return@setOnClickListener
            if (!valid()) {
                prompt.dismiss()
                return@setOnClickListener
            }
            if (JianDownloadHandoff.launch(activity, download.url, privateMode)) {
                cancel() // Release Gecko's pending response; only the host may start this transfer now.
                prompt.dismiss()
            } else {
                content.downloadPromptFeedback.isVisible = true
            }
        }
        prompt.show()
    }

    fun dismiss() {
        val previous = dialog
        dialog = null
        previous?.dismiss()
    }
}
