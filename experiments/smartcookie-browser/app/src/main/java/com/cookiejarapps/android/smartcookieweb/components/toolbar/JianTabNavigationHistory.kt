package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.Context
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.readHistory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.engine.gecko.GeckoEngineSessionState
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.content.HistoryState
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineSessionState
import mozilla.components.concept.engine.history.HistoryItem

internal class JianTabNavigationHistory(private val context: Context, private val current: () -> SessionState?) {
    private var dialog: AlertDialog? = null
    private var source: SessionState? = null

    suspend fun show(forward: Boolean): Boolean {
        val tab = current() ?: return false
        val engine = tab.engineState.engineSession ?: return false
        if (tab.engineState.crashed || tab.content.loading) return false
        dismiss()
        val history = readCurrentHistory(engine) ?: tab.content.history
        if (!current().matchesHistorySource(tab)) return true
        if (!history.matchesPage(tab)) return false
        val indices = navigationHistoryIndices(history, forward)
        if (indices.isEmpty()) return false

        source = tab
        val adapter = object : ArrayAdapter<Int>(context, android.R.layout.simple_list_item_2, android.R.id.text1, indices) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                val item = history.items[indices[position]]
                val title = view.findViewById<TextView>(android.R.id.text1)
                title.text = item.title.ifBlank { item.uri }
                title.maxLines = 1
                title.ellipsize = TextUtils.TruncateAt.END
                val address = view.findViewById<TextView>(android.R.id.text2)
                address.text = item.uri
                address.maxLines = 1
                address.ellipsize = TextUtils.TruncateAt.END
                address.visibility = if (title.text == item.uri) View.GONE else View.VISIBLE
                return view
            }
        }
        val opened = MaterialAlertDialogBuilder(context)
            .setTitle(if (forward) R.string.jian_tab_history_forward else R.string.jian_tab_history_back)
            .setAdapter(adapter) { _, position ->
                if (current().matchesHistorySource(tab)) engine.goToHistoryIndex(indices[position])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        if (tab.content.private) opened.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        opened.setOnDismissListener {
            if (dialog === opened) {
                dialog = null
                source = null
            }
        }
        dialog = opened
        opened.show()
        return true
    }

    private suspend fun readCurrentHistory(engine: EngineSession): HistoryState? {
        val snapshot = CompletableDeferred<GeckoEngineSessionState>()
        val observer = object : EngineSession.Observer {
            override fun onStateUpdated(state: EngineSessionState) {
                if (state is GeckoEngineSessionState) snapshot.complete(state)
            }
        }
        engine.register(observer)
        val fresh = try {
            engine.flushSessionState()
            withTimeoutOrNull(750) { snapshot.await() }
        } finally {
            engine.unregister(observer)
        } ?: return null
        return withContext(Dispatchers.IO) {
            val history = fresh.readHistory() ?: return@withContext null
            HistoryState(history.map { HistoryItem(title = it.title.orEmpty(), uri = it.uri) }, history.currentIndex)
        }
    }

    fun invalidate() {
        val previous = source ?: return
        if (!current().matchesHistorySource(previous)) dismiss()
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
        source = null
    }
}

internal fun navigationHistoryIndices(history: HistoryState, forward: Boolean): List<Int> {
    val current = history.currentIndex
    if (current !in history.items.indices) return emptyList()
    val indices = if (forward) current + 1 until history.items.size else current - 1 downTo 0
    return indices.take(24)
}

internal fun SessionState?.matchesHistorySource(source: SessionState): Boolean =
    this != null && id == source.id && !content.loading && !engineState.crashed &&
        content.private == source.content.private && content.url == source.content.url &&
        content.loadRequest == source.content.loadRequest && content.canGoBack == source.content.canGoBack &&
        content.canGoForward == source.content.canGoForward && engineState.engineSession === source.engineState.engineSession &&
        content.history == source.content.history

internal fun HistoryState.matchesPage(tab: SessionState): Boolean =
    items.getOrNull(currentIndex)?.uri == tab.content.url &&
        (currentIndex > 0) == tab.content.canGoBack && (currentIndex < items.lastIndex) == tab.content.canGoForward
