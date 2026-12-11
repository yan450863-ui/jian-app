package com.cookiejarapps.android.smartcookieweb.updates

import com.squareup.moshi.JsonReader
import okio.Buffer
import java.io.IOException

internal class BrowserUpdateFeed private constructor(
    val versionCode: Long,
    val versionName: String,
    private val assets: Map<String, Asset>,
) {
    data class Asset(val url: String, val size: Long, val sha256: String)

    val releaseUrl: String get() = "https://github.com/yan450863-ui/jian-app/releases/tag/browser-v$versionName"

    fun assetFor(abis: List<String>): Asset? = abis.firstNotNullOfOrNull(assets::get)

    companion object {
        const val URL = "https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/browser.json"
        const val RELEASES_URL = "https://github.com/yan450863-ui/jian-app/releases?q=browser-v&expanded=true"
        private const val RELEASES = "https://github.com/yan450863-ui/jian-app/releases/download"
        private const val MAX_APK_BYTES = 350L * 1024 * 1024
        private val versionPattern = Regex("[0-9]{1,8}(?:\\.[0-9]{1,8}){1,3}")
        private val sha256Pattern = Regex("[a-fA-F0-9]{64}")
        private val suffixByAbi = mapOf("arm64-v8a" to "arm64", "x86_64" to "x86_64")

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
