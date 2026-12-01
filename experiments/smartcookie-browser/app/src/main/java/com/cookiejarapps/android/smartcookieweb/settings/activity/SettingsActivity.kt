package com.cookiejarapps.android.smartcookieweb.settings.activity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.graphics.drawable.ColorDrawable
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ext.isAppInDarkTheme
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.settings.ThemeChoice
import com.cookiejarapps.android.smartcookieweb.settings.fragment.SettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.CustomizationSettingsFragment
import com.cookiejarapps.android.smartcookieweb.settings.fragment.PrivacyAndSecuritySettingsFragment

class SettingsActivity : AppCompatActivity() {
    internal enum class Section { TextSize, Cleanup }
    internal val privateMode get() = intent.getBooleanExtra(EXTRA_PRIVATE, false)

    companion object {
        internal const val RESULT_OPEN_BOOKMARKS = Activity.RESULT_FIRST_USER
        private const val EXTRA_PRIVATE = "private_mode"

        internal fun mainIntent(context: Context, privateMode: Boolean) =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_PRIVATE, privateMode)

        internal fun open(context: Context, section: Section) {
            context.startActivity(Intent(context, SettingsActivity::class.java).putExtra("section", section.name))
        }
    }

    internal fun showBookmarks() {
        if (privateMode) return
        setResult(RESULT_OPEN_BOOKMARKS)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        if (savedInstanceState == null) {
            val section = intent.getStringExtra("section")
            val fragment = when (section) {
                Section.TextSize.name -> CustomizationSettingsFragment().apply {
                    arguments = Bundle().apply { putBoolean("scroll_to_font", true) }
                }
                Section.Cleanup.name -> PrivacyAndSecuritySettingsFragment()
                else -> SettingsFragment()
            }
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.container, fragment)
                .commit()
            when (section) {
                Section.TextSize.name -> setTitle(R.string.jian_web_text_size)
                Section.Cleanup.name -> setTitle(R.string.jian_cleanup)
            }
        }

        // add back arrow to toolbar
        if (supportActionBar != null) {
            supportActionBar!!.setDisplayHomeAsUpEnabled(true)
            supportActionBar!!.setDisplayShowHomeEnabled(true)
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.container)) { v, insets ->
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
            insetsController.isAppearanceLightStatusBars = !isAppInDarkTheme()
            WindowInsetsCompat.CONSUMED
        }
        supportActionBar?.elevation = 0f
        supportActionBar?.setBackgroundDrawable(ColorDrawable(getColor(R.color.jian_browser_system_fill)))
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }
}
