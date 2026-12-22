// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal fun sameMediaOrigin(first: String, second: String): Boolean {
    fun port(uri: URI) = if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
    val a = URI(first)
    val b = URI(second)
    return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && port(a) == port(b)
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class PreviewSource(private val context: Context, private val url: String, private val referrer: String?) {
    val bytes = AtomicLong()
    private val sizes = ConcurrentHashMap<String, Long>()
    private val segments = ConcurrentHashMap<String, String>()

    fun stream(hls: Boolean, local: Boolean): MediaSource {
        val item = MediaItem.fromUri(url)
        if (local) return ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context)).createMediaSource(item)
        if (!hls) return ProgressiveMediaSource.Factory(DataSource.Factory { Source(false, true) }).createMediaSource(item)
        // Manifest and key requests go directly to the network. Only finite, clear media is eligible.
        return HlsMediaSource.Factory(HlsDataSourceFactory { type -> Source(true,
            type == C.DATA_TYPE_MEDIA || type == C.DATA_TYPE_MEDIA_INITIALIZATION) })
            .setPlaylistParserFactory(Parsers()).createMediaSource(item)
    }

    private inner class Parsers : HlsPlaylistParserFactory {
        private val delegate = DefaultHlsPlaylistParserFactory()
        override fun createPlaylistParser() = observe(delegate.createPlaylistParser())
        override fun createPlaylistParser(master: HlsMultivariantPlaylist, previous: HlsMediaPlaylist?) =
            observe(delegate.createPlaylistParser(master, previous))

        private fun observe(parser: ParsingLoadable.Parser<HlsPlaylist>) = ParsingLoadable.Parser<HlsPlaylist> { uri, input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (out.size() + count > 2 * 1024 * 1024) throw IOException("Playlist too large")
                out.write(buffer, 0, count)
            }
            val raw = out.toByteArray()
            val playlist = parser.parse(uri, raw.inputStream())
            if (playlist is HlsMediaPlaylist && playlist.hasEndTag && playlist.protectionSchemes == null &&
                playlist.segments.none { it.drmInitData != null || it.fullSegmentEncryptionKeyUri != null ||
                    it.initializationSegment?.fullSegmentEncryptionKeyUri != null || it.initializationSegment?.drmInitData != null }) {
                val digest = mediaDigest(raw)
                for (segment in playlist.segments) {
                    segments[UriUtil.resolve(playlist.baseUri, segment.url)] = digest
                    segment.initializationSegment?.let { segments[UriUtil.resolve(playlist.baseUri, it.url)] = digest }
                }
            }
            playlist
        }
    }

    private inner class Source(val hls: Boolean, val media: Boolean) : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var delegate: DataSource? = null
        override fun addTransferListener(listener: TransferListener) { listeners.add(listener) }
        override fun open(dataSpec: DataSpec): Long {
            val address = dataSpec.uri.toString()
            val http = DefaultHttpDataSource.Factory().apply {
                if (sameMediaOrigin(url, address)) setDefaultRequestProperties(hlsRequestHeaders(referrer))
            }.createDataSource()
            val digest = if (hls) segments[address] else ""
            val active = if (media && digest != null) {
                val key = mediaKey(address, referrer, digest)
                PreviewCache.playback(context, http, key) { current ->
                    bytes.addAndGet(current - (sizes.put(key, current) ?: 0L))
                }
            } else http
            delegate = active
            listeners.forEach(active::addTransferListener)
            return active.open(dataSpec)
        }
        override fun getUri(): Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()
        override fun read(buffer: ByteArray, offset: Int, length: Int) = checkNotNull(delegate).read(buffer, offset, length)
        override fun close() { delegate?.close(); delegate = null }
    }
}
