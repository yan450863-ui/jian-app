package com.cookiejarapps.android.smartcookieweb.updates

import com.squareup.moshi.JsonReader
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import okio.Buffer
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal class BrowserUpdateFeed private constructor(
    val versionCode: Long,
    val versionName: String,
    private val assets: Map<String, Asset>,
    private val siteCurrent: Boolean = false,
) {
    data class Asset(val url: String, val size: Long, val sha256: String)

    val releaseUrl: String get() = "https://github.com/yan450863-ui/jian-browser/releases/tag/browser-v$versionName"

    fun assetFor(abis: List<String>): Asset? = abis.firstNotNullOfOrNull(assets::get)

    suspend fun downloadFromSources(asset: Asset, attempt: suspend (String) -> Unit) {
        if (asset !in assets.values) invalid()
        val urls = when {
            asset != assets["arm64-v8a"] -> listOf(asset.url)
            siteCurrent -> listOf(SITE_APK, asset.url)
            else -> listOf(asset.url, SITE_APK)
        }
        var failure: IOException? = null
        for (url in urls) {
            coroutineContext.ensureActive()
            try {
                attempt(url)
                return
            } catch (error: IOException) {
                if (failure !is BrowserUpdater.InvalidApk) failure = error
            }
        }
        coroutineContext.ensureActive()
        throw checkNotNull(failure)
    }

    companion object {
        const val URL = "https://raw.githubusercontent.com/yan450863-ui/jian-browser/main/updates/browser.json"
        const val SITE_FEED = "https://jian.sugardot.top/updates/browser.json"
        const val SITE_APK = "https://jian.sugardot.top/download/browser"
        const val RELEASES_URL = "https://github.com/yan450863-ui/jian-browser/releases?q=browser-v&expanded=true"
        private const val RELEASES = "https://github.com/yan450863-ui/jian-browser/releases/download"
        private const val MAX_APK_BYTES = 350L * 1024 * 1024
        private val versionPattern = Regex("[0-9]{1,8}(?:\\.[0-9]{1,8}){1,3}")
        private val sha256Pattern = Regex("[a-fA-F0-9]{64}")
        private val suffixByAbi = mapOf("arm64-v8a" to "arm64", "x86_64" to "x86_64")

        suspend fun latest(fetch: suspend (String) -> BrowserUpdateFeed): BrowserUpdateFeed = coroutineScope {
            // A slow or stale mirror must not hide a newer release on the other channel.
            val siteRequest = async { try { fetch(SITE_FEED) } catch (_: IOException) { null } }
            val githubRequest = async { try { fetch(URL) } catch (_: IOException) { null } }
            val site = siteRequest.await()
            val github = githubRequest.await()
            when {
                site == null -> github ?: throw IOException("No browser update source available")
                github != null && github.versionCode > site.versionCode -> github
                github != null && github.versionCode == site.versionCode &&
                    (github.versionName != site.versionName || github.assets != site.assets) ->
                    throw IOException("Conflicting browser releases")
                else -> BrowserUpdateFeed(site.versionCode, site.versionName, site.assets, siteCurrent = true)
            }
        }

        fun parse(json: String): BrowserUpdateFeed {
            val reader = JsonReader.of(Buffer().writeUtf8(json))
            val root = reader.readJsonValue() as? Map<*, *> ?: invalid()
            if (reader.peek() != JsonReader.Token.END_DOCUMENT || root["schema"] != 1.0) invalid()
            val code = number(root["versionCode"], Int.MAX_VALUE.toLong())
            val version = (root["versionName"] as? String)?.takeIf(versionPattern::matches) ?: invalid()
            val entries = root["assets"] as? Map<*, *> ?: invalid()
            val assets = suffixByAbi.mapNotNull { (abi, suffix) ->
                if (!entries.containsKey(abi)) return@mapNotNull null
                val entry = entries[abi] as? Map<*, *> ?: invalid()
                val size = number(entry["size"], MAX_APK_BYTES)
                val sha256 = (entry["sha256"] as? String)?.takeIf(sha256Pattern::matches) ?: invalid()
                val url = "$RELEASES/browser-v$version/jian-browser-$version-$suffix.apk"
                abi to Asset(url, size, sha256.lowercase())
            }.toMap()
            if (assets.isEmpty()) invalid()
            return BrowserUpdateFeed(code, version, assets)
        }

        private fun number(value: Any?, max: Long): Long {
            val number = value as? Double ?: invalid()
            val integer = number.toLong()
            if (integer !in 1..max || integer.toDouble() != number) invalid()
            return integer
        }

        private fun invalid(): Nothing = throw IOException("Invalid browser update feed")
    }
}
