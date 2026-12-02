package com.cookiejarapps.android.smartcookieweb.addons

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.databinding.ActivityAddOnSettingsBinding
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentAddOnSettingsBinding
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView
import mozilla.components.feature.addons.Addon
import mozilla.components.feature.addons.ui.translateName
import com.cookiejarapps.android.smartcookieweb.ext.components

// An activity to show the settings of an add-on.

class AddonSettingsActivity : AppCompatActivity() {

    lateinit var binding: ActivityAddOnSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityAddOnSettingsBinding.inflate(layoutInflater)
        val view = binding.root

        setContentView(view)


        val addon = intent.getParcelableExtra<Addon>("add_on") ?: run { finish(); return }
        val managementUrl = intent.getStringExtra(EXTRA_MANAGEMENT_URL)
        if (managementUrl != null && !isExtensionManagementUrl(managementUrl)) {
            finish()
            return
        }
        if (managementUrl == null) {
            title = addon.translateName(this)
        } else {
            setTitle(if (addon.id == JianAddon.BlockAds.id) R.string.jian_addon_filter_rules else R.string.jian_addon_dashboard)
            supportActionBar?.apply {
                setDisplayHomeAsUpEnabled(true)
                elevation = 0f
                setBackgroundDrawable(ColorDrawable(getColor(R.color.jian_browser_extension_fill)))
            }
            applyManagementInsets(view)
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.addonSettingsContainer, AddonSettingsFragment.create(addon, managementUrl))
                .commit()
        }
    }

    override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? =
        when (name) {
            EngineView::class.java.name -> components.engine.createView(context, attrs).asView()
            else -> super.onCreateView(parent, name, context, attrs)
        }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun applyManagementInsets(content: View) {
        val appBar = findViewById<View>(androidx.appcompat.R.id.action_bar_container)
        fun update(insets: WindowInsetsCompat) {
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            val contentTop = IntArray(2).also(content::getLocationInWindow)[1]
            val barBottom = appBar?.let { IntArray(2).also(it::getLocationInWindow)[1] + it.height } ?: 0
            val top = (maxOf(safe.top, barBottom) - contentTop).coerceAtLeast(0)
            if (content.paddingTop != top || content.paddingLeft != safe.left ||
                content.paddingRight != safe.right || content.paddingBottom != safe.bottom) {
                content.updatePadding(top = top, left = safe.left, right = safe.right, bottom = safe.bottom)
            }
        }
        appBar?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            ViewCompat.getRootWindowInsets(content)?.let(::update)
        }
        ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
            update(insets)
            insets
        }
        ViewCompat.requestApplyInsets(content)
    }

    companion object {
        private const val EXTRA_MANAGEMENT_URL = "jian_addon_management_url"

        internal fun managementIntent(context: Context, addon: Addon, url: String): Intent =
            Intent(context, AddonSettingsActivity::class.java)
                .putExtra("add_on", addon)
                .putExtra(EXTRA_MANAGEMENT_URL, url)

        private fun isExtensionManagementUrl(url: String): Boolean = Uri.parse(url).let {
            it.scheme == "moz-extension" && !it.host.isNullOrBlank() && it.userInfo == null && it.port == -1
        }
    }

    // A fragment to show the settings of an add-on with [EngineView].
    class AddonSettingsFragment : Fragment() {
        private lateinit var addon: Addon
        private lateinit var engineSession: EngineSession

        private var _binding: FragmentAddOnSettingsBinding? = null
        protected val binding get() = _binding!!

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            addon = requireNotNull(arguments?.getParcelable("add_on"))
            engineSession = components.engine.createSession()

            _binding = FragmentAddOnSettingsBinding.inflate(inflater, container, false)
            val view = binding.root

            return view
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)

            binding.addonSettingsEngineView.render(engineSession)
            (arguments?.getString(EXTRA_MANAGEMENT_URL) ?: addon.installedState?.optionsPageUrl)?.let {
                engineSession.loadUrl(it)
            }
        }

        override fun onDestroyView() {
            engineSession.close()
            super.onDestroyView()
        }

        companion object {
            // Create an [AddonSettingsFragment] with add_on as a required parameter.
            fun create(addon: Addon, managementUrl: String? = null) = AddonSettingsFragment().apply {
                arguments = Bundle().apply {
                    putParcelable("add_on", addon)
                    putString(EXTRA_MANAGEMENT_URL, managementUrl)
                }
            }
        }
    }
}
