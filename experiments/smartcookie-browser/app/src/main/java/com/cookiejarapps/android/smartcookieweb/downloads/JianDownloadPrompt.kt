// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import com.cookiejarapps.android.smartcookieweb.R
import android.widget.Toast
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
        val prompt = showDownloadConfirmation(activity, download.copy(private = privateMode), ::valid,
            local = { named, shown -> accept(named); shown.dismiss() },
            host = if (!eligible) null else { named, shown ->
                if (JianDownloadHandoff.launch(activity, named.url, privateMode, named.fileName, named.contentType, named.referrerUrl)) {
                    cancel()
                    shown.dismiss()
                } else Toast.makeText(activity, R.string.jian_download_handoff_unavailable, Toast.LENGTH_SHORT).show()
            }, cancel = cancel)
        dialog = prompt
        prompt.setOnDismissListener { if (dialog === prompt) dialog = null }
    }

    fun dismiss() {
        val previous = dialog
        dialog = null
        previous?.dismiss()
    }
}
