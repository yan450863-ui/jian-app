package com.cookiejarapps.android.smartcookieweb.browser

import android.content.Context
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.lib.state.ext.flow

internal fun JianPasswords.bindPrompt(owner: LifecycleOwner, context: Context, store: BrowserStore) {
    val passwords = this
    owner.lifecycleScope.launch {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val window = PasswordPromptWindow(context, passwords, owner)
            passwords.presenter = window
            try {
                store.flow(owner).collect { window.checkPage() }
            } finally {
                if (passwords.presenter === window) passwords.presenter = null
                window.close()
            }
        }
    }
}

private class PasswordPromptWindow(
    private val context: Context,
    private val passwords: JianPasswords,
    private val owner: LifecycleOwner,
) : JianPasswords.Presenter {
    private var offer: JianPasswords.Offer? = null
    private var dialog: AlertDialog? = null

    override fun show(offer: JianPasswords.Offer) {
        close()
        this.offer = offer
        val opened = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_password_save_prompt)
            .setMessage(offer.site)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.jian_password_save_action) { _, _ ->
                if (this.offer !== offer) return@setPositiveButton
                this.offer = null
                passwords.save(offer) { saved ->
                    if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        Toast.makeText(context, if (saved) R.string.jian_password_saved else R.string.jian_password_save_failed,
                            Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .create()
        opened.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog = opened
        opened.setOnDismissListener {
            if (dialog === opened) close()
        }
        opened.show()
    }

    override fun remove(sessionId: String, promptId: String) {
        if (offer?.let { it.sessionId == sessionId && it.request.uid == promptId } == true) close()
    }

    fun checkPage() {
        if (offer?.isCurrent?.invoke() == false) close()
    }

    fun close() {
        val request = offer?.request
        val opened = dialog
        offer = null
        dialog = null
        opened?.dismiss()
        request?.onDismiss?.invoke()
    }
}
