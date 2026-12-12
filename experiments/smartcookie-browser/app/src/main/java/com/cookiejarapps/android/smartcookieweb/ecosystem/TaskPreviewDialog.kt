package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.text.TextUtils
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.appcompat.app.AppCompatActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findTab

internal fun AppCompatActivity.showTaskPreview(tabId: String, openTab: () -> Unit): AlertDialog? {
    if (isFinishing || supportFragmentManager.isStateSaved) return null
    val app = components
    val bridge = app.ecosystemPageRead
    val source = app.taskStore
    val density = resources.displayMetrics.density
    val status = TextView(this).apply {
        setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), (8 * density).toInt())
        accessibilityLiveRegion = TextView.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val reader = WebView(this).apply {
        settings.javaScriptEnabled = false
        settings.domStorageEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
    }
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(status)
        addView(reader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            minOf((420 * density).toInt(), (resources.displayMetrics.heightPixels * 0.44f).toInt())))
    }
    var shown: String? = null
    var observer: Job? = null
    fun render(snapshot: TaskPreview?) {
        if (snapshot != null) {
            status.text = getString(R.string.jian_ecosystem_snapshot_at, DateFormat.getTimeInstance().format(Date(snapshot.capturedAt)))
            if (shown != snapshot.snapshot) {
                shown = snapshot.snapshot
                val html = """<!doctype html><meta name="viewport" content="width=device-width, initial-scale=1"><style>body{margin:20px;font:16px/1.55 sans-serif;color:#1e293b;background:#fff;white-space:pre-wrap;overflow-wrap:anywhere}</style><body>${TextUtils.htmlEncode(snapshot.text)}</body>"""
                reader.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        } else {
            status.setText(R.string.jian_ecosystem_snapshot_waiting)
        }
    }
    render(bridge.previewFor(tabId))
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(if (source === app.store) R.string.jian_ecosystem_task_active else R.string.jian_space_ai_active)
        .setView(body)
        .setNegativeButton(R.string.cancel, null)
        .setNeutralButton(R.string.jian_ecosystem_preview_refresh, null)
        .setPositiveButton(R.string.jian_ecosystem_takeover, null)
        .create()
    val cleanup = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) { dialog.dismiss() }
        override fun onDestroy(owner: LifecycleOwner) { dialog.dismiss() }
    }
    lifecycle.addObserver(cleanup)
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.setOnDismissListener {
        observer?.cancel()
        lifecycle.removeObserver(cleanup)
        body.removeView(reader)
        reader.destroy()
    }
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { render(bridge.previewFor(tabId)) }
    val takeover = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    takeover.filterTouchesWhenObscured = true
    takeover.setOnClickListener {
        takeover.isEnabled = false
        lifecycleScope.launch {
            val ready = bridge.takeOver(tabId)
            if (!dialog.isShowing || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            if (ready && source.state.findTab(tabId) != null) {
                dialog.dismiss()
                openTab()
            } else {
                status.setText(R.string.jian_ecosystem_takeover_pending)
                takeover.isEnabled = source.state.findTab(tabId) != null
            }
        }
    }
    observer = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            bridge.taskTab.collect { task ->
                if (task != tabId) {
                    dialog.setTitle(R.string.jian_ecosystem_task_ended)
                    if (shown == null) status.setText(R.string.jian_ecosystem_snapshot_missing)
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
                    takeover.setText(R.string.jian_ecosystem_open_result)
                    takeover.isEnabled = source.state.findTab(tabId) != null
                }
            }
        }
    }
    return dialog
}
