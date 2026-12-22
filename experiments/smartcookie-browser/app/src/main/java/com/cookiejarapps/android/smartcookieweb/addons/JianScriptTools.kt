package com.cookiejarapps.android.smartcookieweb.addons

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.engine.webextension.InstallationMethod
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.concept.engine.webextension.WebExtensionInstallException
import mozilla.components.feature.addons.Addon
import mozilla.components.feature.addons.AddonManagerException
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper
import mozilla.components.support.webextensions.WebExtensionSupport
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.resume
import com.google.android.material.R as MaterialResources

internal enum class JianAddon(val id: String, val slug: String, val title: Int, val settingsPage: String, val localSha256: String) {
    Scripts("firefox@tampermonkey.net", "tampermonkey", R.string.jian_scripts, "options.html",
        "190031c78dbc5696114835601f2c8e6b855ad1e134df5df278f8fc158c065908"),
    BlockAds("uBlock0@raymondhill.net", "ublock-origin", R.string.jian_block_ads, "dashboard.html",
        "5ffd52b863d5a02a639423e90252f7a7f8866c5599e360970f4d1f69dfc4b74a"),
}

internal object JianScriptTools {
    fun open(context: Context, tool: JianAddon) {
        context.startActivity(Intent(context, JianScriptToolsActivity::class.java).putExtra("tool", tool.name))
    }
}

class JianScriptToolsActivity : AppCompatActivity() {
    private val prompts = ViewBoundFeatureWrapper<WebExtensionPromptFeature>()
    private lateinit var tool: JianAddon
    private lateinit var body: LinearLayout
    private var busy = false
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) installLocal(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tool = JianAddon.entries.firstOrNull { it.name == intent.getStringExtra("tool") } ?: run { finish(); return }
        title = getString(if (tool == JianAddon.BlockAds) R.string.jian_addon_options else R.string.jian_scripts_settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.elevation = 0f
        supportActionBar?.setBackgroundDrawable(ColorDrawable(getColor(R.color.jian_browser_extension_fill)))
        val padding = dp(20)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(padding, padding, padding, padding)
        }
        val content = android.widget.ScrollView(this).apply { addView(body) }
        setContentView(content)
        val appBar = findViewById<View>(androidx.appcompat.R.id.action_bar_container)
        fun padContent(insets: WindowInsetsCompat) {
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val contentY = IntArray(2).also(content::getLocationInWindow)[1]
            val barBottom = appBar?.let { IntArray(2).also(it::getLocationInWindow)[1] + it.height } ?: 0
            val top = (maxOf(bars.top, barBottom) - contentY).coerceAtLeast(0)
            if (content.paddingTop != top || content.paddingLeft != bars.left ||
                content.paddingRight != bars.right || content.paddingBottom != bars.bottom) {
                content.updatePadding(top = top, left = bars.left, right = bars.right, bottom = bars.bottom)
            }
        }
        appBar?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            ViewCompat.getRootWindowInsets(content)?.let(::padContent)
        }
        ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
            padContent(insets)
            insets
        }
        prompts.set(WebExtensionPromptFeature(components.store, { emptyList() }, this, content, supportFragmentManager,
            onLinkClicked = { url, _ -> openTab(url) }), owner = this, view = content)
        refresh()
    }

    private fun refresh(feedback: Int? = null) {
        busy = true
        drawStatus(R.string.jian_addon_loading)
        lifecycleScope.launch {
            try {
                showAddon(components.addonManager.getAddonByID(tool.id), feedback = feedback)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: AddonManagerException) {
                drawStatus(R.string.jian_addon_error)
                button(R.string.jian_addon_retry, MaterialResources.attr.materialButtonStyle) { refresh() }
            } finally {
                busy = false
            }
        }
    }

    private fun showAddon(addon: Addon?, feedback: Int? = null) {
        val enabled = addon?.isEnabled() == true
        drawStatus(when {
            addon == null -> R.string.jian_addon_not_installed
            enabled -> R.string.jian_addon_enabled
            else -> R.string.jian_addon_disabled
        })
        feedback?.let(::showFeedback)
        if (addon == null) {
            button(R.string.jian_addon_install, MaterialResources.attr.materialButtonStyle) {
                install("https://addons.mozilla.org/firefox/downloads/latest/${tool.slug}/latest.xpi", InstallationMethod.MANAGER)
            }
            button(R.string.jian_addon_install_file) { pickFile.launch(arrayOf("*/*")) }
            return
        }
        if (enabled) {
            if (tool == JianAddon.BlockAds) {
                button(R.string.jian_ad_lists, MaterialResources.attr.materialButtonStyle) {
                    openManagementPage(addon, "3p-filters.html")
                }
                button(R.string.jian_ad_custom) { openManagementPage(addon, "1p-filters.html") }
                button(R.string.jian_ad_trusted) { openManagementPage(addon, "whitelist.html") }
                button(R.string.jian_ad_dashboard) { openManagementPage(addon) }
            } else {
                button(R.string.jian_addon_dashboard, MaterialResources.attr.materialButtonStyle) {
                    openManagementPage(addon)
                }
            }
        }
        val toggleStyle = if (enabled) MaterialResources.attr.materialButtonOutlinedStyle else MaterialResources.attr.materialButtonStyle
        button(if (enabled) R.string.jian_addon_disable else R.string.jian_addon_enable, toggleStyle) {
            if (busy) return@button
            busy = true
            drawStatus(R.string.jian_addon_loading)
            if (enabled) components.addonManager.disableAddon(addon, onSuccess = { changed() }, onError = { changed(true) })
            else components.addonManager.enableAddon(addon, onSuccess = { changed() }, onError = { changed(true) })
        }
        button(R.string.jian_addon_remove, androidx.appcompat.R.attr.borderlessButtonStyle) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.jian_addon_remove)
                .setMessage(getString(R.string.jian_addon_remove_confirm, getString(tool.title)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.jian_addon_remove) { _, _ ->
                    busy = true
                    drawStatus(R.string.jian_addon_loading)
                    components.addonManager.uninstallAddon(addon, onSuccess = { changed() }, onError = { _, _ -> changed(true) })
                }.show()
        }
    }

    private fun openManagementPage(displayedAddon: Addon, panel: String? = null) {
        if (busy) return
        busy = true
        drawStatus(R.string.jian_addon_loading)
        lifecycleScope.launch {
            try {
                val lookup = withTimeoutOrNull(4500) { Result.success(components.addonManager.getAddonByID(tool.id)) }
                if (lookup == null) {
                    showAddon(displayedAddon, R.string.jian_addon_page_unavailable)
                    return@launch
                }
                val current = lookup.getOrThrow()
                if (current?.isEnabled() != true) {
                    showAddon(current)
                    return@launch
                }
                val installed = WebExtensionSupport.installedExtensions[tool.id]
                val url = managementUrl(installed, current.installedState?.optionsPageUrl)
                    ?: managementUrl(queryInstalledExtension(), null)
                if (url == null) {
                    showAddon(current, R.string.jian_addon_page_unavailable)
                } else {
                    showAddon(current)
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        val target = if (tool == JianAddon.BlockAds && panel != null) {
                            Uri.parse(url).buildUpon().path("/dashboard.html").clearQuery().fragment(panel).build().toString()
                        } else url
                        startActivity(AddonSettingsActivity.managementIntent(this@JianScriptToolsActivity, current, target))
                    }
                }
            } catch (_: AddonManagerException) {
                ensureActive()
                showAddon(displayedAddon, R.string.jian_addon_page_unavailable)
            } finally {
                busy = false
            }
        }
    }

    private fun managementUrl(extension: WebExtension?, installedUrl: String?): String? {
        if (extension == null || !extension.isEnabled()) return null
        val metadata = extension.getMetadata()
        fun extensionUri(value: String?): Uri? = value?.let(Uri::parse)?.takeIf {
            it.scheme == "moz-extension" && !it.host.isNullOrBlank() && it.userInfo == null && it.port == -1
        }
        val base = extensionUri(metadata?.baseUrl)
        return sequenceOf(metadata?.optionsPageUrl, installedUrl).mapNotNull(::extensionUri)
            .firstOrNull { base == null || base.host == it.host }?.toString()
            ?: base?.let { Uri.withAppendedPath(it, tool.settingsPage).toString() }
    }

    private suspend fun queryInstalledExtension(): WebExtension? = withTimeoutOrNull(2500) {
        suspendCancellableCoroutine { continuation ->
            components.engine.listInstalledWebExtensions(
                onSuccess = { extensions ->
                    if (continuation.isActive) continuation.resume(extensions.firstOrNull { it.id == tool.id })
                },
                onError = { if (continuation.isActive) continuation.resume(null) },
            )
        }
    }

    private fun install(url: String, method: InstallationMethod, localFile: File? = null) {
        busy = true
        drawStatus(R.string.jian_addon_loading)
        components.addonManager.installAddon(url, method,
            onSuccess = { localFile?.delete(); changed() },
            onError = { error ->
                localFile?.delete()
                changed(error !is WebExtensionInstallException.UserCancelled)
            },
        )
    }

    private fun installLocal(uri: Uri) {
        busy = true
        drawStatus(R.string.jian_addon_loading)
        lifecycleScope.launch {
            var file: File? = null
            try {
                val verified = withContext(Dispatchers.IO) {
                    val staging = File.createTempFile("jian-addon-", ".xpi", cacheDir).also { file = it }
                    val digest = MessageDigest.getInstance("SHA-256")
                    val stream = contentResolver.openInputStream(uri) ?: throw IOException("Could not open extension")
                    stream.use { input ->
                        staging.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val size = input.read(buffer)
                                if (size < 0) break
                                total += size
                                if (total > 12 * 1024 * 1024) throw IOException("Extension file exceeds limit")
                                digest.update(buffer, 0, size)
                                output.write(buffer, 0, size)
                            }
                        }
                    }
                    digest.digest().joinToString("") { "%02x".format(it) } == tool.localSha256
                }
                val local = file ?: throw IOException("Extension cache unavailable")
                if (!verified) throw IOException("Extension file does not match the official release")
                install(Uri.fromFile(local).toString(), InstallationMethod.FROM_FILE, local)
                file = null
            } catch (_: IOException) {
                showLocalFileError()
            } catch (_: SecurityException) {
                showLocalFileError()
            } finally {
                file?.delete()
            }
        }
    }

    private fun showLocalFileError() {
        refresh(R.string.jian_addon_file_invalid)
    }

    private fun changed(error: Boolean = false) = runOnUiThread {
        if (!isFinishing && !isDestroyed) {
            refresh(R.string.jian_addon_error.takeIf { error })
        }
    }

    private fun openTab(url: String) {
        val tabId = components.tabsUseCases.addTab(url, selectTab = true, private = false)
        startActivity(BrowserActivity.showTabIntent(this, tabId))
        finish()
    }

    private fun drawStatus(message: Int) {
        body.removeAllViews()
        if (tool == JianAddon.BlockAds) {
            val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
            body.addView(TextView(this).apply {
                setText(R.string.jian_guard_title)
                textSize = 17f
                setTextColor(getColor(R.color.jian_browser_ink))
            }, rowLayout(4))
            fun guard(key: String, label: Int, default: Boolean) {
                body.addView(androidx.appcompat.widget.SwitchCompat(this).apply {
                    setText(label)
                    textSize = 15f
                    minimumHeight = dp(48)
                    isChecked = prefs.getBoolean(key, default)
                    setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
                }, rowLayout(0))
            }
            guard("jian_block_popups", R.string.jian_guard_popup, true)
            guard("jian_block_cross_site", R.string.jian_guard_jump, true)
            guard("jian_deny_apps", R.string.jian_guard_apps, false)
            showFeedback(R.string.jian_guard_tip)
        }
        val tone = if (message == R.string.jian_addon_enabled) JianChromeStyle.Tone.Extension else JianChromeStyle.Tone.System
        val ink = getColor(tone.ink)
        body.addView(TextView(this).apply {
            text = if (tool == JianAddon.BlockAds) getString(R.string.jian_ad_engine_status, getString(message)) else getString(message)
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            val icon = if (tool == JianAddon.BlockAds) R.drawable.jian_chrome_shield else R.drawable.jian_chrome_script
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = dp(8)
            compoundDrawableTintList = ColorStateList.valueOf(ink)
            setTextColor(ink)
            background = JianChromeStyle.shape(this@JianScriptToolsActivity, getColor(tone.fill), 12)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, rowLayout(0))
    }

    private fun showFeedback(message: Int) {
        body.addView(TextView(this).apply {
            setText(message)
            setTextColor(getColor(R.color.jian_browser_ink))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, rowLayout(8))
    }

    private fun button(label: Int, @AttrRes style: Int = MaterialResources.attr.materialButtonOutlinedStyle, action: () -> Unit) {
        body.addView(MaterialButton(this, null, style).apply {
            setText(label)
            isAllCaps = false
            minimumHeight = dp(52)
            setOnClickListener { action() }
        }, rowLayout(8))
    }

    private fun rowLayout(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int) = JianChromeStyle.dp(this, value)

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
