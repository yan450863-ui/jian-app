package com.cookiejarapps.android.smartcookieweb.history

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.ActivityHistoryBinding
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.settings.activity.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.VisitInfo

class HistoryActivity : AppCompatActivity(), SearchView.OnQueryTextListener {
    private lateinit var binding: ActivityHistoryBinding
    private lateinit var rows: HistoryItemRecyclerViewAdapter
    private var history: List<VisitInfo>? = null
    private var query = ""
    private var searchJob: Job? = null
    private val removing = mutableSetOf<Pair<String, Long>>()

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
        query = savedInstanceState?.getString(SEARCH_QUERY).orEmpty()
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setBackgroundDrawable(ColorDrawable(getColor(R.color.jian_browser_library_fill)))
            elevation = 0f
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = true
            WindowInsetsCompat.CONSUMED
        }

        rows = HistoryItemRecyclerViewAdapter(onOpen = { openSelected(it.url) }, onMenu = ::showVisitMenu)
        binding.list.adapter = rows
        binding.historyRetry.setOnClickListener { loadHistory() }
        loadHistory()
    }

    private fun loadHistory() {
        showStatus(R.string.jian_history_loading)
        lifecycleScope.launch {
            try {
                history = withContext(Dispatchers.IO) { components.historyStorage.getDetailedVisits(0).reversed() }
                renderHistory()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showStatus(R.string.jian_history_load_failed, canRetry = true)
            }
        }
    }

    private fun renderHistory() {
        val visits = history ?: return
        val filter = query.trim()
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            val matching = if (filter.isEmpty()) visits else withContext(Dispatchers.Default) {
                visits.filter { it.url.contains(filter, ignoreCase = true) || it.title?.contains(filter, ignoreCase = true) == true }
            }
            rows.submitList(matching) {
                if (query.trim() != filter || history !== visits) return@submitList
                if (matching.isEmpty()) {
                    showStatus(if (visits.isEmpty()) R.string.jian_history_empty else R.string.jian_history_no_results)
                } else {
                    binding.historyStatus.isVisible = false
                    binding.list.isVisible = true
                }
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
        val actions = intArrayOf(R.string.open_new, R.string.open_new_private,
            R.string.mozac_selection_context_menu_share, R.string.copy, R.string.remove_history_item)
        MaterialAlertDialogBuilder(this)
            .setTitle(visit.displayTitle())
            .setItems(actions.map(::getText).toTypedArray()) { _, index ->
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

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.search_menu, menu)
        val searchItem = menu.findItem(R.id.search)
        searchItem.iconTintList = ColorStateList.valueOf(getColor(R.color.jian_browser_library_ink))
        val searchView = searchItem.actionView as SearchView
        searchView.queryHint = getString(R.string.jian_history_search)
        searchView.setOnQueryTextListener(this)
        val savedQuery = query
        if (savedQuery.isNotEmpty()) {
            searchItem.expandActionView()
            searchView.setQuery(savedQuery, false)
            searchView.clearFocus()
        }
        return true
    }

    override fun onQueryTextChange(query: String?): Boolean {
        val text = query.orEmpty()
        if (this.query != text) {
            this.query = text
            renderHistory()
        }
        return true
    }

    override fun onQueryTextSubmit(query: String?): Boolean = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SEARCH_QUERY, query)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != android.R.id.home) return super.onOptionsItemSelected(item)
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    companion object {
        private const val SEARCH_QUERY = "history_search_query"

        internal fun openIntent(context: Context) = Intent(context, HistoryActivity::class.java)
    }
}
