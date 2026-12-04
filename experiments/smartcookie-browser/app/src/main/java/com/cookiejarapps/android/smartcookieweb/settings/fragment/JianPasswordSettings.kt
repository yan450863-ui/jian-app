package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.JianPasswords
import com.cookiejarapps.android.smartcookieweb.browser.passwordResult
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class JianPasswordSettings(private val fragment: Fragment) {
    private var dialog: AlertDialog? = null
    private var work: Job? = null
    private var unlockId: String? = null
    private val unlock = fragment.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = unlockId
        unlockId = null
        if (id != null && result.resultCode == Activity.RESULT_OK) reveal(id)
    }

    fun open() = openWithQuery("")

    private fun openWithQuery(query: String) {
        runBound {
            val accounts = passwordResult { accounts() }
            when {
                accounts == null -> showMessage(R.string.jian_password_read_failed) { openWithQuery(query) }
                accounts.isEmpty() -> showMessage(R.string.jian_password_empty)
                else -> openList(accounts, query)
            }
        }
    }

    fun close() {
        work?.cancel()
        work = null
        dialog?.dismiss()
        dialog = null
    }

    fun destroyView() {
        close()
        unlockId = null
    }

    private fun openList(accounts: List<JianPasswords.SavedAccount>, initialQuery: String) {
        val context = fragment.requireContext()
        fun dp(value: Int) = JianChromeStyle.dp(context, value)
        val search = AppCompatEditText(context).apply {
            setHint(R.string.jian_password_search_hint)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            minHeight = dp(48)
            setPaddingRelative(dp(12), 0, dp(8), 0)
            setBackgroundResource(R.drawable.jian_tab_search_field)
            setText(initialQuery)
            setSelection(length())
        }
        val clear = JianChromeStyle.icon(context, R.drawable.mozac_ic_cross_circle_24,
            context.getString(R.string.jian_password_clear_search)) { search.text?.clear() }
        val searchRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(search, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(clear, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val rows = object : ArrayAdapter<JianPasswords.SavedAccount>(context, android.R.layout.simple_list_item_1) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as TextView
                val account = requireNotNull(getItem(position))
                row.text = accountLabel(account)
                row.tag = account
                return row
            }
        }
        val list = ListView(context).apply { adapter = rows }
        val noMatches = TextView(context).apply {
            setText(R.string.jian_password_no_matches)
            setPadding(dp(12), dp(16), dp(12), dp(16))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val results = FrameLayout(context).apply {
            addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(noMatches, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        list.emptyView = noMatches
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            isFocusableInTouchMode = true
            addView(searchRow)
            addView(results)
            requestFocus()
        }
        fun filter() {
            val query = search.text.toString()
            val matches = filterSavedAccounts(accounts, query)
            rows.setNotifyOnChange(false)
            rows.clear()
            rows.addAll(matches)
            rows.notifyDataSetChanged()
            list.setSelection(0)
            if (query.isEmpty() && clear.hasFocus()) search.requestFocus()
            clear.visibility = if (query.isEmpty()) View.INVISIBLE else View.VISIBLE
        }
        search.doAfterTextChanged { filter() }
        filter()
        list.setOnItemClickListener { _, row, position, _ ->
            val account = row.tag as? JianPasswords.SavedAccount
            if (account != null && position in 0 until rows.count && account == rows.getItem(position)) {
                val query = search.text.toString()
                openAccount(account, query)
            }
        }
        show(MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_password_manage)
            .setView(content)
            .setNegativeButton(R.string.cancel, null))
    }

    private fun accountLabel(account: JianPasswords.SavedAccount): String =
        if (account.username.isBlank()) account.origin else "${account.origin}\n${account.username}"

    private fun openAccount(account: JianPasswords.SavedAccount, query: String) {
        val context = fragment.requireContext()
        val actions = arrayOf(context.getString(R.string.jian_password_show), context.getString(R.string.jian_password_delete))
        show(MaterialAlertDialogBuilder(context)
            .setTitle(accountLabel(account))
            .setItems(actions) { _, index ->
                if (index == 0) askToUnlock(account.id) else confirmDelete(account, query)
            }
            .setNegativeButton(R.string.jian_password_back_to_accounts) { _, _ -> openWithQuery(query) })
    }

    @Suppress("DEPRECATION")
    private fun askToUnlock(id: String) {
        val context = fragment.requireContext()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val intent = if (keyguard?.isDeviceSecure == true) {
            keyguard.createConfirmDeviceCredentialIntent(context.getString(R.string.jian_password_show), null)
        } else null
        if (intent == null) {
            showMessage(R.string.jian_password_lock_required)
            return
        }
        unlockId = id
        try {
            unlock.launch(intent)
        } catch (_: ActivityNotFoundException) {
            unlockId = null
            showMessage(R.string.jian_password_lock_unavailable)
        } catch (_: SecurityException) {
            unlockId = null
            showMessage(R.string.jian_password_lock_unavailable)
        }
    }

    private fun reveal(id: String) {
        val owner = fragment.viewLifecycleOwnerLiveData.value ?: return
        owner.lifecycleScope.launch {
            owner.lifecycle.withResumed {
                runBound {
                    val secret = passwordResult { reveal(id) }
                    if (secret == null) {
                        showMessage(R.string.jian_password_read_failed)
                    } else {
                        show(MaterialAlertDialogBuilder(fragment.requireContext())
                            .setTitle(R.string.jian_password_show)
                            .setMessage(secret)
                            .setPositiveButton(R.string.mozac_feature_prompts_ok, null))
                    }
                }
            }
        }
    }

    private fun confirmDelete(account: JianPasswords.SavedAccount, query: String) {
        val context = fragment.requireContext()
        show(MaterialAlertDialogBuilder(context)
            .setTitle(R.string.jian_password_delete)
            .setMessage(context.getString(R.string.jian_password_delete_question, accountLabel(account)))
            .setNegativeButton(R.string.cancel) { _, _ -> openWithQuery(query) }
            .setPositiveButton(R.string.jian_password_delete) { _, _ ->
                runBound {
                    if (passwordResult { remove(account.id) } == true) openWithQuery(query)
                    else showMessage(R.string.jian_password_delete_failed) { openWithQuery(query) }
                }
            })
    }

    private fun showMessage(message: Int, retry: (() -> Unit)? = null) {
        val builder = MaterialAlertDialogBuilder(fragment.requireContext()).setMessage(message)
        if (retry == null) builder.setPositiveButton(R.string.mozac_feature_prompts_ok, null)
        else builder.setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.jian_password_retry) { _, _ -> retry() }
        show(builder)
    }

    private fun show(builder: MaterialAlertDialogBuilder) {
        val owner = fragment.viewLifecycleOwnerLiveData.value ?: return
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        dialog?.dismiss()
        val opened = builder.create()
        opened.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        opened.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog = opened
        opened.setOnDismissListener { if (dialog === opened) dialog = null }
        opened.show()
    }

    private fun runBound(action: suspend JianPasswords.() -> Unit) {
        val owner = fragment.viewLifecycleOwnerLiveData.value ?: return
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val passwords = fragment.requireContext().components.passwords
        work?.cancel()
        work = owner.lifecycleScope.launch { passwords.action() }
    }
}

private val accountSearchWhitespace = Regex("[\\s\\p{Z}]+")

internal fun filterSavedAccounts(accounts: List<JianPasswords.SavedAccount>, query: String): List<JianPasswords.SavedAccount> {
    val terms = query.split(accountSearchWhitespace).filter(String::isNotEmpty)
    if (terms.isEmpty()) return accounts
    return accounts.filter { account ->
        terms.all { account.origin.contains(it, ignoreCase = true) || account.username.contains(it, ignoreCase = true) }
    }
}
