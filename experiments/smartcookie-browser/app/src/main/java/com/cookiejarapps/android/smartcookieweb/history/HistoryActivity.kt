package com.cookiejarapps.android.smartcookieweb.history

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import mozilla.components.concept.storage.VisitInfo

import android.content.ClipData
import android.content.ClipboardManager
import androidx.core.content.ContextCompat.getSystemService
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.ThemeChoice


class HistoryActivity : AppCompatActivity(), SearchView.OnQueryTextListener {

    var history: List<VisitInfo>? = null
    private val fromSettings get() = intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)

    private fun openSelected(url: String, newTab: Boolean = false, privateMode: Boolean = false) {
        if (fromSettings) {
            val tabId = components.tabsUseCases.addTab(url, selectTab = true, private = privateMode)
            startActivity(BrowserActivity.showTabIntent(this, tabId))
            finish()
        } else {
            onBackPressed()
            if (newTab) components.tabsUseCases.addTab(url, selectTab = true, private = privateMode)
            else components.sessionUseCases.loadUrl(url)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.JianHistoryTheme)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setBackgroundDrawable(ColorDrawable(getColor(R.color.jian_browser_library_fill)))
            elevation = 0f
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.history)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            val insetsController = WindowCompat.getInsetsController(window, v)
            insetsController.isAppearanceLightStatusBars = true
            WindowInsetsCompat.CONSUMED
        }

        val recyclerView = findViewById<RecyclerView>(R.id.list)
        recyclerView.layoutManager = LinearLayoutManager(this)
        GlobalScope.launch {
            history = components.historyStorage.getDetailedVisits(0).reversed()
            runOnUiThread {
                recyclerView.adapter = HistoryItemRecyclerViewAdapter(
                    history!!
                )
            }
        }

        recyclerView.addOnItemTouchListener(
            HistoryRecyclerViewItemTouchListener(
                this,
                recyclerView,
                object : HistoryRecyclerViewItemTouchListener.OnItemClickListener {
                    override fun onItemClick(view: View?, position: Int) {
                        openSelected((recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(position).url)
                    }

                    override fun onLongItemClick(view: View?, position: Int) {
                        val items = arrayOf(
                            resources.getString(R.string.open_new),
                            resources.getString(R.string.open_new_private),
                            resources.getString(R.string.mozac_selection_context_menu_share),
                            resources.getString(R.string.copy),
                            resources.getString(R.string.remove_history_item)
                        )

                        MaterialAlertDialogBuilder(this@HistoryActivity)
                            .setTitle(resources.getString(R.string.action_history))
                            .setItems(items) { dialog, which ->
                                when (which) {
                                    0 -> {
                                        openSelected(
                                            (recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(
                                                position
                                            ).url,
                                            newTab = true,
                                        )
                                    }
                                    1 -> {
                                        openSelected(
                                            (recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(
                                                position
                                            ).url,
                                            newTab = true,
                                            privateMode = true,
                                        )
                                    }
                                    2 -> {
                                        val shareIntent = Intent(Intent.ACTION_SEND)
                                        shareIntent.type = "text/plain"
                                        shareIntent.putExtra(
                                            Intent.EXTRA_TEXT,
                                            (recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(
                                                position
                                            ).url
                                        )
                                        ContextCompat.startActivity(
                                            this@HistoryActivity,
                                            Intent.createChooser(
                                                shareIntent,
                                                resources.getString(R.string.mozac_selection_context_menu_share)
                                            ).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            null
                                        )
                                    }
                                    3 -> {
                                        val clipboard = getSystemService(
                                            this@HistoryActivity,
                                            ClipboardManager::class.java
                                        )
                                        val clip = ClipData.newPlainText(
                                            "URL",
                                            (recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(
                                                position
                                            ).url
                                        )
                                        clipboard?.setPrimaryClip(clip)
                                    }
                                    4 -> {
                                        GlobalScope.launch {
                                            components.historyStorage.deleteVisit(
                                                (recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(
                                                    position
                                                ).url,
                                                (recyclerView.adapter as HistoryItemRecyclerViewAdapter).getItem(
                                                    position
                                                ).visitTime
                                            )
                                            history = components.historyStorage.getDetailedVisits(0)
                                                .reversed()
                                            runOnUiThread {
                                                recyclerView.adapter =
                                                    HistoryItemRecyclerViewAdapter(
                                                        history!!
                                                    )
                                                (recyclerView.adapter as HistoryItemRecyclerViewAdapter).notifyItemRemoved(
                                                    position
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                }
            )
        )
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.search_menu, menu)

        val searchItem: MenuItem = menu.findItem(R.id.search)
        searchItem.iconTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.jian_browser_library_ink))
        val searchView: SearchView = searchItem.actionView as SearchView
        searchView.setOnQueryTextListener(this)

        return super.onCreateOptionsMenu(menu)
    }

    override fun onQueryTextChange(query: String?): Boolean {
        (findViewById<RecyclerView>(R.id.list).adapter as HistoryItemRecyclerViewAdapter).getFilter()
            ?.filter(query)
        return false
    }

    override fun onQueryTextSubmit(query: String?): Boolean {
        return false
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                onBackPressed()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        private const val EXTRA_FROM_SETTINGS = "from_settings"

        internal fun openFromSettings(context: Context) {
            context.startActivity(Intent(context, HistoryActivity::class.java).putExtra(EXTRA_FROM_SETTINGS, true))
        }
    }
}
