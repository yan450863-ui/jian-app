package com.cookiejarapps.android.smartcookieweb.utils

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.view.textclassifier.TextClassifier
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.core.content.getSystemService
import com.cookiejarapps.android.smartcookieweb.R
import mozilla.components.support.utils.SafeUrl
import mozilla.components.support.utils.WebURLFinder
import mozilla.components.support.base.utils.MAX_URI_LENGTH

private const val MIME_TYPE_TEXT_PLAIN = "text/plain"
private const val MIME_TYPE_TEXT_HTML = "text/html"

class ClipboardHandler(val context: Context) {
    private val clipboard = context.getSystemService<ClipboardManager>()!!

    var text: String?
        get() {
            if (!clipboard.isPrimaryClipEmpty() &&
                (clipboard.isPrimaryClipPlainText() ||
                        clipboard.isPrimaryClipHtmlText())
            ) {
                return firstSafePrimaryClipItemText
            }
            return null
        }
        set(value) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Text", value))
        }

    val url: String?
        get() {
            return text?.let {
                val finder = WebURLFinder(it)
                finder.bestWebURL()
            }
        }

    internal fun containsURL(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val description = clipboard.primaryClipDescription
            // An IllegalStateException is thrown if the url is too long.
            val score =
                try {
                    description?.getConfidenceScore(TextClassifier.TYPE_URL) ?: 0F
                } catch (e: IllegalStateException) {
                    0F
                }
            score >= 0.7F
        } else {
            !extractURL().isNullOrEmpty()
        }
    }

    fun extractURL(): String? {
        return text?.let {
            if (it.length > MAX_URI_LENGTH) {
                return null
            }

            val finder = WebURLFinder(it)
            finder.bestWebURL()
        }
    }

    private fun ClipboardManager.isPrimaryClipPlainText() =
        primaryClipDescription?.hasMimeType(MIME_TYPE_TEXT_PLAIN) ?: false

    private fun ClipboardManager.isPrimaryClipHtmlText() =
        primaryClipDescription?.hasMimeType(MIME_TYPE_TEXT_HTML) ?: false

    private fun ClipboardManager.isPrimaryClipEmpty() = primaryClip?.itemCount == 0

    private val ClipboardManager.firstPrimaryClipItem: ClipData.Item?
        get() = primaryClip?.getItemAt(0)

    @VisibleForTesting
    internal val firstSafePrimaryClipItemText: String?
        get() = SafeUrl.stripUnsafeUrlSchemes(context, clipboard.firstPrimaryClipItem?.text)
}

internal fun Context.copyCleanLink(url: String, privatePage: Boolean) = copyBrowserLink(url, privatePage, clean = true)

internal fun Context.copyBrowserLink(url: String, privatePage: Boolean, clean: Boolean = false) {
    val label = if (clean) R.string.jian_browser_copy_clean_link else R.string.copy
    val clip = ClipData.newPlainText(getString(label), url)
    if (privatePage) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    val copied = try {
        getSystemService<ClipboardManager>()?.setPrimaryClip(clip) != null
    } catch (_: SecurityException) {
        false
    }
    val status = when {
        !copied -> R.string.jian_browser_copy_clean_link_failed
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> return
        clean -> R.string.jian_browser_clean_link_copied
        else -> R.string.copied
    }
    Toast.makeText(this, status, Toast.LENGTH_SHORT).show()
}
