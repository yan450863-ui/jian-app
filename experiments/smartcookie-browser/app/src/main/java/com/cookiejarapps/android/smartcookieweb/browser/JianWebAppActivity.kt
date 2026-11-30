// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser

import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.cookiejarapps.android.smartcookieweb.IntentReceiverActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findCustomTab
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.EngineView
import mozilla.components.concept.engine.manifest.WebAppManifest
import mozilla.components.feature.pwa.ext.toCustomTabConfig
import mozilla.components.feature.session.SessionFeature
import mozilla.components.lib.state.ext.flow
import mozilla.components.ui.icons.R as Icons

/** A separate task for a pinned web app. The address stays visible in every display mode. */
internal class JianWebAppActivity : AppCompatActivity() {
    private var tabId: String? = null
    private var engineView: EngineView? = null
    private var feature: SessionFeature? = null
    private lateinit var root: LinearLayout
    private lateinit var origin: TextView
    private lateinit var address: TextView
    private lateinit var back: View
    private lateinit var open: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data?.takeIf { intent.action == ACTION_OPEN } ?: return finish()
        val startUrl = uri.toString()
        if (!JianWebAppUrl.browserUrl(startUrl) || !uri.scheme.equals("https", true)) return finish()
        makeViews()
        origin.setText(R.string.jian_pwa_loading)
        address.text = startUrl
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (feature?.onBackPressed() != true) finish()
            }
        })

        lifecycleScope.launch {
            val manifest = try {
                components.webAppManifestStorage.loadManifest(startUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (manifest?.startUrl != startUrl || !JianWebAppUrl.accepts(manifest, startUrl)) {
                openInBrowser(startUrl)
                finish()
                return@launch
            }
            val oldId = savedInstanceState?.getString(KEY_TAB)
            val existing = oldId?.let(components.store.state::findCustomTab)
            val id = existing?.takeIf { it.content.webAppManifest?.startUrl == startUrl }?.id
                ?: components.customTabsUseCases.addWebApp(
                    url = startUrl,
                    source = SessionState.Source.Internal.HomeScreen,
                    customTabConfig = manifest.toCustomTabConfig(),
                    webAppManifest = manifest,
                )
            tabId = id
            createSessionView(id, manifest)
        }
    }

    private fun makeViews() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(JianChromeStyle.color(context, R.color.jian_browser_surface))
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        back = JianChromeStyle.icon(this, Icons.drawable.mozac_ic_back_24, getString(R.string.jian_browser_back)) {
            onBackPressedDispatcher.onBackPressed()
        }
        origin = TextView(this).apply {
            textSize = 15f
            setTextColor(JianChromeStyle.color(context, R.color.jian_browser_ink))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        address = TextView(this).apply {
            textSize = 13f
            setTextColor(JianChromeStyle.color(context, R.color.jian_browser_muted))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_LTR
        }
        open = JianChromeStyle.icon(this, R.drawable.ic_baseline_open_in_new, getString(R.string.jian_pwa_open_browser)) {
            tabId?.let(components.store.state::findCustomTab)?.content?.url?.let(::openInBrowser)
        }.apply { isEnabled = false }
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(origin)
            addView(address)
        }
        val touch = JianChromeStyle.dp(this, 48)
        row.addView(back, LinearLayout.LayoutParams(touch, touch))
        row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(open, LinearLayout.LayoutParams(touch, touch))
        root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }

    private suspend fun createSessionView(id: String, manifest: WebAppManifest) {
        val view = components.engine.createView(this, null)
        engineView = view
        view.onCreate()
        view.setActivityContext(this)
        root.addView(view.asView(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val session = SessionFeature(components.store, components.sessionUseCases.goBack,
            components.sessionUseCases.goForward, view, id)
        feature = session
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            view.onStart()
            session.start()
            try {
                components.store.flow().collect { state ->
                    val tab = state.findCustomTab(id) ?: return@collect
                    val content = tab.content
                    val url = content.url
                    val inside = JianWebAppUrl.accepts(manifest, url) && content.securityInfo.isSecure
                    val host = android.net.Uri.parse(url).host
                    origin.text = if (inside) host else if (host == null) getString(R.string.jian_pwa_outside)
                        else getString(R.string.jian_pwa_outside_host, host)
                    address.text = url
                    open.isEnabled = JianWebAppUrl.browserUrl(url)
                }
            } finally {
                session.stop()
                view.onStop()
            }
        }
    }

    private fun openInBrowser(url: String) {
        if (!JianWebAppUrl.browserUrl(url)) return
        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url), this, IntentReceiverActivity::class.java))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_TAB, tabId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        engineView?.onDestroy()
        if (!isChangingConfigurations) tabId?.let { components.customTabsUseCases.remove(it) }
    }

    companion object {
        const val ACTION_OPEN = "cn.jianbrowser.smartcookielab.OPEN_WEB_APP"
        private const val KEY_TAB = "web_app_tab"
    }
}
