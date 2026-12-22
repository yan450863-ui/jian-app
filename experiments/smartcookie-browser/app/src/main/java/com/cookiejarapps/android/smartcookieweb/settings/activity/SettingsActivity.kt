package com.cookiejarapps.android.smartcookieweb.settings.activity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui.BookmarkFragment
import com.cookiejarapps.android.smartcookieweb.ext.isAppInDarkTheme
import com.cookiejarapps.android.smartcookieweb.history.HistoryActivity
import com.cookiejarapps.android.smartcookieweb.offline.OfflineLibraryActivity
import com.cookiejarapps.android.smartcookieweb.settings.fragment.AboutSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.AdvancedSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.CustomizationSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.GeneralSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.ImportExportSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.MultiAppSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.PrivacyAndSecuritySettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.SettingsFragment

class SettingsActivity : AppCompatActivity() {
    internal enum class Section { TextSize, Cleanup, PersonalCenter }
    internal val privateMode get() = intent.getBooleanExtra(EXTRA_PRIVATE, false)
    private val entrySection get() = intent.getStringExtra(EXTRA_SECTION)
    private val libraryPage = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OPEN_PAGE) result.data?.let(::returnPageToBrowser)
    }

    companion object {
        internal const val RESULT_OPEN_PAGE = Activity.RESULT_FIRST_USER
        internal const val EXTRA_PAGE_URL = "page_url"
        internal const val EXTRA_PAGE_NEW_TAB = "page_new_tab"
        internal const val EXTRA_PAGE_PRIVATE = "page_private"
        private const val EXTRA_PRIVATE = "private_mode"
        private const val EXTRA_SECTION = "section"
        private const val BOOKMARK_SHEET = "jian_settings_bookmarks"

        internal fun mainIntent(context: Context, privateMode: Boolean) =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_PRIVATE, privateMode)

        internal fun pageResult(url: String, newTab: Boolean, privateMode: Boolean = false) = Intent()
            .putExtra(EXTRA_PAGE_URL, url)
            .putExtra(EXTRA_PAGE_NEW_TAB, newTab || privateMode)
            .putExtra(EXTRA_PAGE_PRIVATE, privateMode)

        internal fun open(context: Context, section: Section) {
            context.startActivity(Intent(context, SettingsActivity::class.java).putExtra(EXTRA_SECTION, section.name))
        }
    }

    internal fun showBookmarks() {
        val fragments = supportFragmentManager
        if (!privateMode && !isFinishing && !fragments.isStateSaved &&
            fragments.findFragmentByTag(BOOKMARK_SHEET) == null) {
            BookmarkFragment().showNow(fragments, BOOKMARK_SHEET)
        }
    }

    internal fun openBookmarkInBrowser(url: String, newTab: Boolean) {
        returnPageToBrowser(pageResult(url, newTab))
    }

    internal fun showHistory() {
        openLibrary(HistoryActivity.openIntent(this))
    }

    internal fun showOfflineLibrary() {
        openLibrary(OfflineLibraryActivity.settingsIntent(this))
    }

    private fun openLibrary(page: Intent) {
        if (!privateMode && !isFinishing && !supportFragmentManager.isStateSaved) {
            libraryPage.launch(page)
        }
    }

    private fun returnPageToBrowser(page: Intent) {
        if (privateMode || isFinishing) return
        setResult(RESULT_OPEN_PAGE, page)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        if (savedInstanceState == null) {
            val fragment = when (entrySection) {
                Section.TextSize.name -> CustomizationSettingsFragment().apply {
                    arguments = Bundle().apply { putBoolean("scroll_to_font", true) }
                }
                Section.Cleanup.name -> PrivacyAndSecuritySettingsFragment()
                Section.PersonalCenter.name -> ImportExportSettingsFragment()
                else -> SettingsFragment()
            }
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.container, fragment)
                .commit()
        }

        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
            elevation = 0f
            setBackgroundDrawable(ColorDrawable(getColor(R.color.jian_browser_system_fill)))
        }
        supportFragmentManager.addOnBackStackChangedListener(::updatePageTitle)
        updatePageTitle()

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.container)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
                        or WindowInsetsCompat.Type.ime()
            )
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            val insetsController = WindowCompat.getInsetsController(window, v)
            insetsController.isAppearanceLightStatusBars = !isAppInDarkTheme()
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun updatePageTitle() {
        val fragments = supportFragmentManager
        val title = if (fragments.backStackEntryCount == 0) {
            when (entrySection) {
                Section.TextSize.name -> R.string.jian_web_text_size
                Section.Cleanup.name -> R.string.jian_cleanup
                Section.PersonalCenter.name -> R.string.jian_header_backup_title
                else -> R.string.settings
            }
        } else {
            when (fragments.findFragmentById(R.id.container)) {
                is GeneralSettingsFragment -> R.string.settings_general
                is CustomizationSettingsFragment -> R.string.jian_layout_settings
                is com.cookiejarapps.android.smartcookieweb.settings.fragment.VideoSettingsFragment -> R.string.jian_video_settings
                is PrivacyAndSecuritySettingsFragment -> R.string.settings_privacy_and_security
                is ImportExportSettingsFragment -> R.string.jian_header_backup_title
                is AdvancedSettingsFragment -> R.string.settings_advanced
                is MultiAppSettingsFragment -> R.string.jian_multi_app_title
                is AboutSettingsFragment -> R.string.settings_about
                else -> R.string.settings
            }
        }
        setTitle(title)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }
}
