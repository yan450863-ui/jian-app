package com.cookiejarapps.android.smartcookieweb.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.preference.PreferenceManager
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal fun defaultQuality(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
    .getString("jian_video_quality", "0")?.toIntOrNull() ?: 0

// Heights are sorted in descending order. Zero preserves adaptive playback.
internal fun List<Int>.resolveQuality(wanted: Int): Int = when {
    isEmpty() || wanted == 0 -> 0
    wanted < 0 -> first()
    else -> firstOrNull { it <= wanted } ?: last()
}

internal fun qualitySelectionIndex(selectedHeight: Int?, choices: List<Int>): Int =
    selectedHeight?.let { height -> choices.indexOf(height).takeIf { it >= 0 }?.plus(1) } ?: 0

@androidx.annotation.OptIn(UnstableApi::class)
internal object StreamQuality {
    private val client = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()

    fun variants(master: HlsMultivariantPlaylist): Map<Int, String> = master.variants
        .filter { it.format.height > 0 && it.format.roleFlags and C.ROLE_FLAG_TRICK_PLAY == 0 &&
            JianDownloadHandoff.publicUrl(it.url.toString(), false) != null }
        .sortedWith(compareByDescending<HlsMultivariantPlaylist.Variant> { it.format.height }
            .thenByDescending { it.format.bitrate })
        .distinctBy { it.format.height }.associate { it.format.height to it.url.toString() }

    data class Info(val options: Map<Int, String> = emptyMap(), val rates: Map<Int, Long> = emptyMap(),
        val seconds: Long = 0, val live: Boolean = false)

    suspend fun inspect(item: MediaSniffer.Candidate): Info = withContext(Dispatchers.IO) {
        val rates = mutableMapOf<Int, Long>()
        var duration = 0L
        var live = false
        fun playlist(url: String): Map<Int, String> {
            if (JianDownloadHandoff.publicUrl(url, false) == null || !sameMediaOrigin(item.url, url)) return emptyMap()
            val request = Request.Builder().url(url).apply {
                hlsRequestHeaders(item.referrerUrl).forEach { (name, value) -> header(name, value) }
            }.build()
            return client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyMap()
                val source = response.body?.source() ?: return@use emptyMap()
                if (source.request(256 * 1024L + 1)) return@use emptyMap()
                val bytes = source.readByteArray()
                val text = bytes.decodeToString().removePrefix("\uFEFF").trimStart()
                if (!text.startsWith("#EXTM3U") || "#EXT-X-SESSION-KEY:" in text) return@use emptyMap()
                val master = runCatching { HlsPlaylistParser().parse(Uri.parse(url), bytes.inputStream()) }.getOrNull()
                if (master is androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist) {
                    live = !master.hasEndTag && master.playlistType != androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist.PLAYLIST_TYPE_VOD
                    if (!live) duration = (master.durationUs + 500000) / 1000000
                    return@use emptyMap()
                }
                if (master is HlsMultivariantPlaylist) {
                    val parsed = variants(master)
                    master.variants.forEach { variant ->
                        val format = variant.format
                        if (parsed[format.height] == variant.url.toString()) rates[format.height] = format.bitrate.toLong()
                    }
                    if (parsed.isNotEmpty()) return@use parsed
                }
                val resolution = Regex("(?:^|,)RESOLUTION=\\d+x(\\d+)(?:,|$)")
                val choices = sortedMapOf<Int, String>(reverseOrder())
                text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.zipWithNext().forEach { (tag, path) ->
                    if (tag.startsWith("#EXT-X-STREAM-INF:") && !path.startsWith('#')) {
                        val height = resolution.find(tag.substringAfter(':'))?.groupValues?.get(1)?.toIntOrNull()
                        val target = androidx.media3.common.util.UriUtil.resolve(url, path)
                        if (height != null && height > 0 && target != url && JianDownloadHandoff.publicUrl(target, false) != null) {
                            choices[height] = target
                            Regex("(?:^|,)BANDWIDTH=(\\d+)").find(tag.substringAfter(':'))?.groupValues?.get(1)?.toLongOrNull()?.let { rates[height] = it }
                        }
                    }
                }
                choices
            }
        }
        fun read(url: String) = try { playlist(url) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { emptyMap<Int, String>() }
        val options = read(item.url)
        options.values.firstOrNull { it != item.url && sameMediaOrigin(item.url, it) }?.let { read(it) }
        Info(options, rates, duration, live)
    }
}
