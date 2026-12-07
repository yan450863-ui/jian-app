// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import java.net.URI
import java.text.Normalizer
import java.util.Locale

internal object DownloadNames {
    private val forbidden = Regex("[\\p{Cc}\\p{Cf}<>:\"/\\\\|?*]")
    private val extension = Regex("[a-zA-Z0-9]{1,12}")
    private val opaque = Regex("(?i)(?:[a-f0-9]{16,}|[a-z0-9_-]{32,})")
    private val generic = setOf("index", "download", "videoplayback", "play", "video", "audio", "file", "stream")
    private val extensions = mapOf(
        "video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov",
        "video/x-matroska" to "mkv", "audio/mpeg" to "mp3", "audio/mp4" to "m4a",
        "audio/aac" to "aac", "audio/ogg" to "ogg", "audio/flac" to "flac", "audio/wav" to "wav",
        "application/vnd.apple.mpegurl" to "m3u8", "application/x-mpegurl" to "m3u8",
        "audio/mpegurl" to "m3u8", "audio/x-mpegurl" to "m3u8",
    )

    fun valid(value: String): String? = value.trim().takeIf {
        it.isNotEmpty() && it != "." && it != ".." && !it.endsWith('.') &&
            !forbidden.containsMatchIn(it) && it.toByteArray(Charsets.UTF_8).size <= 240
    }

    fun edited(value: String, original: String): String? {
        val name = valid(value) ?: return null
        val suffix = suffix(original)
        return valid(if (suffix != null && suffix(name) == null) "$name.$suffix" else name)
    }

    fun suggestion(url: String, serverName: String?, pageTitle: String?, mime: String?, hls: Boolean = false): String {
        val fromUrl = runCatching { URI(url).path.substringAfterLast('/') }.getOrNull()
        val rawName = serverName?.takeIf(String::isNotBlank) ?: fromUrl.orEmpty()
        val clean = clean(rawName)
        val suffix = if (hls) "m3u8" else extensions[mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)]
            ?: suffix(clean)
        val stem = clean.substringBeforeLast('.', clean)
        val title = clean(pageTitle.orEmpty())
        val base = if ((stem.lowercase(Locale.ROOT) in generic || opaque.matches(stem) || clean.isBlank()) && title.isNotBlank()) {
            title
        } else clean.ifBlank { "download" }
        val named = when {
            suffix == null -> base
            suffix(base).equals(suffix, ignoreCase = true) -> base
            suffix(base) != null && base == clean -> base.substringBeforeLast('.') + ".$suffix"
            else -> "$base.$suffix"
        }
        return limit(named)
    }

    private fun clean(value: String) = forbidden.replace(
        Normalizer.normalize(value, Normalizer.Form.NFC), "_",
    ).trim().trimEnd('.').takeUnless { it == "." || it == ".." }.orEmpty()

    private fun suffix(value: String) = value.substringAfterLast('.', "").takeIf(extension::matches)

    private fun limit(value: String): String {
        val suffix = suffix(value)?.let { ".$it" }.orEmpty()
        var stem = if (suffix.isEmpty()) value else value.dropLast(suffix.length)
        while ((stem + suffix).toByteArray(Charsets.UTF_8).size > 240 && stem.isNotEmpty()) {
            stem = stem.dropLast(if (stem.last().isLowSurrogate() && stem.length > 1) 2 else 1)
        }
        return (stem.ifBlank { "download" } + suffix)
    }
}
