package com.cookiejarapps.android.smartcookieweb.history

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.ActivityHistoryBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.VisitInfo

class HistoryActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHistoryBinding
    private lateinit var rows: HistoryItemRecyclerViewAdapter
    private var history: List<VisitInfo>? = null
    private var query = HistorySearchQuery("")
    private var shownQuery: HistorySearchQuery? = null
    private var unfilteredScroll: Parcelable? = null
    private var searchJob: Job? = null
    private val removing = mutableSetOf<Pair<String, Long>>()
    private var reloadAfterCleanup = false

    private fun openSelected(url: String, newTab: Boolean = false, privateMode: Boolean = false) {
        if (isFinishing) return
        setResult(SettingsActivity.RESULT_OPEN_PAGE, SettingsActivity.pageResult(url, newTab, privateMode))
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.JianHistoryTheme)
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        query = HistorySearchQuery(savedInstanceState?.getString(SEARCH_QUERY).orEmpty())
        binding.historyBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.historyClean.setOnClickListener {
            reloadAfterCleanup = true
            SettingsActivity.open(this, SettingsActivity.Section.Cleanup)
        }
        binding.historySearch.setText(query.text)
        binding.historySearchClear.visibility = if (query.text.isEmpty()) View.INVISIBLE else View.VISIBLE
        binding.historySearch.doAfterTextChanged {
            binding.historySearchClear.visibility = if (it.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
            onSearchTextChanged(it?.toString())
        }
        binding.historySearchClear.setOnClickListener { binding.historySearch.text?.clear() }
        binding.historySearch.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                getSystemService(InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(binding.historySearch.windowToken, 0)
                binding.historySearch.clearFocus()
                true
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = true
            WindowInsetsCompat.CONSUMED
        }

        rows = HistoryItemRecyclerViewAdapter(this, onOpen = { visit ->
            if (canActOnVisit(visit)) openSelected(visit.url)
        }, onMenu = ::showVisitMenu)
        binding.list.adapter = rows
        binding.historyRetry.setOnClickListener { loadHistory() }
        loadHistory()
    }

    private fun loadHistory() {
        showStatus(R.string.jian_history_loading)
        lifecycleScope.launch {
            try {
                history = withContext(Dispatchers.IO) {
                    components.historyStorage.getDetailedVisits(0).asReversed().sortedByDescending { it.visitTime }
                }
                renderHistory()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showStatus(R.string.jian_history_load_failed, canRetry = true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (reloadAfterCleanup) {
            reloadAfterCleanup = false
            loadHistory()
        } else renderHistory()
    }

    private fun renderHistory() {
        val visits = history ?: return
        val filter = query
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            val matching = withContext(Dispatchers.Default) {
                buildHistoryRows(visits, filter, ZonedDateTime.now())
            }
            rows.submitList(matching) {
                if (query !== filter || history !== visits) return@submitList
                if (matching.isEmpty()) {
                    showStatus(if (visits.isEmpty()) R.string.jian_history_empty else R.string.jian_history_no_results)
                } else {
                    binding.historyStatus.isVisible = false
                    binding.list.isVisible = true
                    if (filter.isEmpty) {
                        unfilteredScroll?.let { binding.list.layoutManager?.onRestoreInstanceState(it) }
                        unfilteredScroll = null
                    } else if (shownQuery !== filter) {
                        binding.list.stopScroll()
                        binding.list.scrollToPosition(0)
                    }
                }
                shownQuery = filter
            }
        }
    }

    private fun showStatus(message: Int, canRetry: Boolean = false) {
        binding.list.isVisible = false
        binding.historyStatusMessage.setText(message)
        binding.historyRetry.isVisible = canRetry
        binding.historyStatus.isVisible = true
    }

    private fun showVisitMenu(visit: VisitInfo) {
        if (!canActOnVisit(visit)) return
        val actions = intArrayOf(R.string.open_new, R.string.open_new_private,
            R.string.mozac_selection_context_menu_share, R.string.copy, R.string.remove_history_item)
        MaterialAlertDialogBuilder(this)
            .setTitle(visit.displayTitle())
            .setItems(actions.map(::getText).toTypedArray()) { _, index ->
                if (!canActOnVisit(visit)) return@setItems
                when (actions[index]) {
                    R.string.open_new -> openSelected(visit.url, newTab = true)
                    R.string.open_new_private -> openSelected(visit.url, newTab = true, privateMode = true)
                    R.string.mozac_selection_context_menu_share -> {
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, visit.url)
                        startActivity(Intent.createChooser(share, getText(R.string.mozac_selection_context_menu_share)))
                    }
                    R.string.copy -> getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("URL", visit.url))
                    R.string.remove_history_item -> removeVisit(visit)
                }
            }
            .show()
    }

    private fun canActOnVisit(visit: VisitInfo): Boolean {
        if (isFinishing) return false
        if (query.matches(visit) && (visit.url to visit.visitTime) !in removing && history?.contains(visit) == true) {
            return true
        }
        Snackbar.make(binding.root, R.string.jian_history_entry_changed, Snackbar.LENGTH_SHORT).show()
        return false
    }

    private fun removeVisit(visit: VisitInfo) {
        val key = visit.url to visit.visitTime
        if (!removing.add(key)) return
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { components.historyStorage.deleteVisit(visit.url, visit.visitTime) }
                history = history?.filterNot { it.url == visit.url && it.visitTime == visit.visitTime }
                renderHistory()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Snackbar.make(binding.root, R.string.jian_history_remove_failed, Snackbar.LENGTH_LONG).show()
            } finally {
                removing.remove(key)
            }
        }
    }

    private fun onSearchTextChanged(query: String?) {
        val text = query.orEmpty()
        if (this.query.text != text) {
            val filter = HistorySearchQuery(text)
            if (!filter.isEmpty && shownQuery?.isEmpty == true && unfilteredScroll == null && binding.list.isVisible) {
                unfilteredScroll = binding.list.layoutManager?.onSaveInstanceState()
            }
            this.query = filter
            renderHistory()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SEARCH_QUERY, query.text)
    }

    companion object {
        private const val SEARCH_QUERY = "history_search_query"

        internal fun openIntent(context: Context) = Intent(context, HistoryActivity::class.java)
    }
}
