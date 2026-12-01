package com.cookiejarapps.android.smartcookieweb.addons

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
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
        val padding = (20 * resources.displayMetrics.density).toInt()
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

    private fun refresh() {
        busy = true
        drawStatus(R.string.jian_addon_loading)
        lifecycleScope.launch {
            try {
                showAddon(components.addonManager.getAddonByID(tool.id))
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: AddonManagerException) {
                drawStatus(R.string.jian_addon_error)
                button(R.string.jian_addon_retry, ::refresh)
            } finally {
                busy = false
            }
        }
    }

    private fun showAddon(addon: Addon?, pageUnavailable: Boolean = false) {
        val enabled = addon?.isEnabled() == true
        drawStatus(when {
            addon == null -> R.string.jian_addon_not_installed
            enabled -> R.string.jian_addon_enabled
            else -> R.string.jian_addon_disabled
        })
        if (addon == null) {
            button(R.string.jian_addon_install) {
                install("https://addons.mozilla.org/firefox/downloads/latest/${tool.slug}/latest.xpi", InstallationMethod.MANAGER)
            }
            button(R.string.jian_addon_install_file) { pickFile.launch(arrayOf("*/*")) }
            return
        }
        if (enabled) {
            if (pageUnavailable) body.addView(TextView(this).apply {
                setText(R.string.jian_addon_page_unavailable)
            })
            button(if (tool == JianAddon.Scripts) R.string.jian_addon_dashboard else R.string.jian_addon_filter_rules) {
                openManagementPage(addon)
            }
        }
        button(if (enabled) R.string.jian_addon_disable else R.string.jian_addon_enable) {
            if (busy) return@button
            busy = true
            drawStatus(R.string.jian_addon_loading)
            if (enabled) components.addonManager.disableAddon(addon, onSuccess = { changed() }, onError = { changed(true) })
            else components.addonManager.enableAddon(addon, onSuccess = { changed() }, onError = { changed(true) })
        }
        button(R.string.jian_addon_remove) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.jian_addon_remove)
                .setMessage(getString(R.string.jian_addon_remove_confirm, getString(tool.title)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    busy = true
                    drawStatus(R.string.jian_addon_loading)
                    components.addonManager.uninstallAddon(addon, onSuccess = { changed() }, onError = { _, _ -> changed(true) })
                }.show()
        }
    }

    private fun openManagementPage(displayedAddon: Addon) {
        if (busy) return
        busy = true
        drawStatus(R.string.jian_addon_loading)
        lifecycleScope.launch {
            try {
                val lookup = withTimeoutOrNull(4500) { Result.success(components.addonManager.getAddonByID(tool.id)) }
                if (lookup == null) {
                    showAddon(displayedAddon, pageUnavailable = true)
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
                if (url == null) showAddon(current, pageUnavailable = true)
                else openTab(url)
            } catch (_: AddonManagerException) {
                ensureActive()
                showAddon(displayedAddon, pageUnavailable = true)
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
        Toast.makeText(this, R.string.jian_addon_file_invalid, Toast.LENGTH_LONG).show()
        refresh()
    }

    private fun changed(error: Boolean = false) = runOnUiThread {
        if (!isFinishing && !isDestroyed) {
            if (error) Toast.makeText(this, R.string.jian_addon_error, Toast.LENGTH_SHORT).show()
            refresh()
        }
    }

    private fun openTab(url: String) {
        val tabId = components.tabsUseCases.addTab(url, selectTab = true, private = false)
        startActivity(BrowserActivity.showTabIntent(this, tabId))
        finish()
    }

    private fun drawStatus(message: Int) {
        body.removeAllViews()
        body.addView(TextView(this).apply { setText(message); textSize = 16f })
    }

    private fun button(label: Int, action: () -> Unit) {
        body.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(label)
            setOnClickListener { action() }
        })
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
