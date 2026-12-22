// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.content.Context
import android.text.InputType
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AlertDialog
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.DialogJianDownloadPromptBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import mozilla.components.browser.state.state.content.DownloadState

internal class DownloadQuality(val options: Map<Int, String>, var height: Int) {
    val variant get() = options[height]
}

internal fun showDownloadConfirmation(
    context: Context,
    download: DownloadState,
    valid: () -> Boolean,
    local: ((DownloadState, AlertDialog) -> Unit)?,
    host: ((DownloadState, AlertDialog) -> Unit)?,
    cancel: () -> Unit = {},
    previewInfo: String? = null,
    quality: DownloadQuality? = null,
): AlertDialog {
    val builder = MaterialAlertDialogBuilder(context)
    val content = DialogJianDownloadPromptBinding.inflate(LayoutInflater.from(builder.context))
    val initialName = download.fileName?.let(DownloadNames::valid)
        ?: DownloadNames.suggestion(download.url, download.fileName, null, download.contentType)
    content.downloadPromptName.apply {
        setText(initialName)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            if (download.private) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
        setSelection(0, initialName.lastIndexOf('.').takeIf { it > 0 } ?: initialName.length)
    }
    content.downloadPromptDetails.text = listOfNotNull(
        downloadSourceHost(download.url)?.let { BidiFormatter.getInstance().unicodeWrap(it, TextDirectionHeuristicsCompat.LTR) },
        download.contentLength?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) },
    ).joinToString(" · ")
    if (local != null && !download.private) {
        val folder = download.directoryPath.trimEnd('/').substringAfterLast('/')
        if (folder.isNotBlank()) content.downloadPromptDetails.append("\n保存位置    " + folder)
        if (previewInfo != null) content.downloadPromptDetails.append("\n" + previewInfo)
        content.downloadPromptDetails.setLineSpacing(8 * context.resources.displayMetrics.density, 1f)
    }
    val heights = listOf(0) + quality?.options.orEmpty().keys
    if (quality != null && heights.size > 2) content.downloadQuality.apply {
        isVisible = true
        adapter = android.widget.ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
            heights.map { if (it == 0) "最高可下载画质" else "${it}p" })
        setSelection(heights.indexOf(quality.height).coerceAtLeast(0))
    }
    content.downloadPromptLocal.apply {
        cornerRadius = (26 * resources.displayMetrics.density).toInt()
        backgroundTintList = android.content.res.ColorStateList.valueOf(com.cookiejarapps.android.smartcookieweb.media.OCEAN)
    }
    content.downloadPromptDetails.isVisible = content.downloadPromptDetails.text.isNotEmpty()
    content.downloadPromptLocal.isVisible = local != null
    content.downloadPromptHost.isVisible = host != null
    val prompt = builder
        .setTitle(if (download.private) R.string.jian_downloads_private else R.string.jian_download_confirm_title)
        .setView(content.root)
        .setNegativeButton(R.string.jian_download_confirm_cancel) { _, _ -> if (valid()) cancel() }
        .create()
    if (download.private) prompt.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    prompt.setOnCancelListener { if (valid()) cancel() }
    fun submit(action: ((DownloadState, AlertDialog) -> Unit)?) {
        if (!prompt.isShowing || action == null) return
        if (!valid()) { prompt.dismiss(); return }
        val name = DownloadNames.edited(content.downloadPromptName.text.toString(), initialName)
        if (name == null) { content.downloadPromptName.error = context.getString(R.string.jian_download_name_invalid); return }
        if (quality != null && content.downloadQuality.isVisible) {
            quality.height = heights.getOrElse(content.downloadQuality.selectedItemPosition) { 0 }
        }
        action(download.copy(fileName = name), prompt)
    }
    content.downloadPromptName.doAfterTextChanged { content.downloadPromptName.error = null }
    content.downloadPromptLocal.setOnClickListener { submit(local) }
    content.downloadPromptHost.setOnClickListener { submit(host) }
    content.downloadPromptName.setOnEditorActionListener { _, action, _ ->
        if (action == EditorInfo.IME_ACTION_DONE) { submit(local ?: host); true } else false
    }
    prompt.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    prompt.show()
    prompt.window?.apply {
        setGravity(android.view.Gravity.BOTTOM)
        setLayout(minOf(context.resources.displayMetrics.widthPixels, (560 * context.resources.displayMetrics.density).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT)
    }
    return prompt
}
