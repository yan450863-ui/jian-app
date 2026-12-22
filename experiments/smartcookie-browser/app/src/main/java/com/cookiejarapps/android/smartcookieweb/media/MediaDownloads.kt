// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import cn.jianapp.BrowserHlsExport
import cn.jianapp.downloader.core.HlsVod
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.downloads.DownloadNames
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import com.cookiejarapps.android.smartcookieweb.ext.components
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

/** Only explicitly confirmed media tasks get this marker. Ordinary browser downloads keep Gecko's client. */
internal object MediaDownloads {
    private fun preferences(context: Context) = context.getSharedPreferences("jian_video_tasks", Context.MODE_PRIVATE)
    fun canSave(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun proposal(context: Context, item: MediaSniffer.Candidate, page: String?, sessionId: String? = null): DownloadState {
        val url = requireNotNull(JianDownloadHandoff.publicUrl(item.url, false))
        val hls = item.kind == MediaSniffer.Kind.HLS
        val type = if (hls) "video/mp4" else item.contentType
        val name = DownloadNames.suggestion(url, item.fileName, page, type)
        return DownloadState(url = url, sessionId = sessionId, contentType = type, fileName = name,
            referrerUrl = hlsRequestHeaders(item.referrerUrl)["Referer"],
            directoryPath = context.components.downloadFileUtils.currentDownloadLocation)
    }

    fun enqueue(context: Context, named: DownloadState, kind: MediaSniffer.Kind, variant: String? = null) {
        require(!named.private && JianDownloadHandoff.publicUrl(named.url, false) != null)
        val hls = kind == MediaSniffer.Kind.HLS
        val task = if (hls) named.copy(fileName = DownloadNames.suggestion(named.url, named.fileName, null, "video/mp4")) else named
        if (hls || kind == MediaSniffer.Kind.Video) {
            val preferred = variant?.let { JianDownloadHandoff.publicUrl(it, false) }.orEmpty()
            preferences(context).edit().putString(task.id, if (hls) "hls\n$preferred" else "video").apply()
        }
        context.components.store.dispatch(DownloadAction.AddDownloadAction(task))
        Toast.makeText(context, R.string.jian_sniffer_download_queued, Toast.LENGTH_SHORT).show()
    }

    fun marker(context: Context, task: DownloadState) = if (task.private) null else preferences(context).getString(task.id, null)
    fun forget(context: Context, id: String) {
        val prefs = preferences(context)
        if (prefs.contains(id)) prefs.edit().remove(id).apply()
    }

    fun openIntent(context: Context, task: DownloadState, original: Intent): Intent {
        val uri = original.data ?: return original
        val video = task.contentType?.startsWith("video/", true) == true ||
            task.fileName?.substringAfterLast('.')?.lowercase() in setOf("mp4", "webm", "mkv", "mov", "m4v")
        return if (video && !task.private && uri.scheme == "content") HlsPlaybackActivity.localIntent(context, uri)
            else original
    }
}

/** HLS always reloads the playlist, then matches cached bytes against its exact digest and URI range. */
internal class BrowserVod(private val task: DownloadState) : HlsVod.Transport {
    private val cancelled = AtomicBoolean()
    @Volatile private var call: okhttp3.Call? = null
    private var manifest = ""
    private val headers = hlsRequestHeaders(task.referrerUrl)

    fun cancel() { cancelled.set(true); call?.cancel() }
    private fun checkActive() { if (cancelled.get()) throw InterruptedIOException() }

    fun download(dir: File, target: File, variant: String, progress: HlsVod.Progress) {
        val engine = HlsVod(this, variant.takeIf { it.isNotEmpty() }?.let(URI::create))
        val playlist = try {
            engine.download(URI.create(task.url), headers, dir, ::checkActive, progress)
        } catch (e: IOException) {
            if (e.message?.let { text -> listOf("直播", "加密", "独立音轨", "不支持", "未完成").any(text::contains) } == true)
                throw UnsupportedMediaException(e)
            throw e
        }
        checkActive()
        try {
            BrowserHlsExport.save(playlist, target, cancelled)
        } catch (e: Exception) {
            if (e.message?.contains("空间不足") == true) throw IOException("ENOSPC", e)
            throw MediaExportException(e)
        }
    }

    override fun onMediaPlaylist(uri: URI, bytes: ByteArray) { manifest = mediaDigest(bytes) }

    override fun open(target: URI, offset: Long, length: Long, playlist: Boolean): HlsVod.Response {
        checkActive()
        val range = length >= 0
        if (!playlist) {
            val key = mediaKey(target.toString(), task.referrerUrl, manifest)
            PreviewCache.read(key, offset, length)?.let { hit ->
                return object : HlsVod.Response {
                    override fun status() = if (range) 206 else 200
                    override fun header(name: String) = when (name) {
                        "Content-Length" -> hit.length.toString()
                        "Content-Range" -> if (range) "bytes $offset-${offset + length - 1}/*" else null
                        else -> null
                    }
                    override fun uri() = target
                    override fun body() = hit.input
                    override fun close() = hit.input.close()
                }
            }
        }
        var url = target.toASCIIString()
        var sendHeaders = sameMediaOrigin(task.url, url)
        repeat(6) {
            checkActive()
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
            if (range) request.header("Range", "bytes=$offset-${offset + length - 1}")
            if (sendHeaders) headers.forEach { (key, value) -> request.header(key, value) }
            val nextCall = client.newCall(request.build())
            call = nextCall
            checkActive()
            val response = nextCall.execute()
            if (!response.isRedirect) return object : HlsVod.Response {
                override fun status() = response.code
                override fun header(name: String) = response.header(name)
                override fun uri() = response.request.url.toUri()
                override fun body() = response.body?.byteStream() ?: throw IOException("Empty response")
                override fun close() = response.close()
            }
            response.use {
                val next = response.header("Location")?.let(response.request.url::resolve) ?: throw IOException("Redirect")
                if (response.request.url.isHttps && !next.isHttps) throw IOException("Insecure redirect")
                url = JianDownloadHandoff.publicUrl(next.toString(), false) ?: throw IOException("Invalid redirect")
                sendHeaders = sendHeaders && sameMediaOrigin(task.url, url)
            }
        }
        throw IOException("Redirect limit")
    }

    companion object {
        private val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false).followSslRedirects(false).build()
    }
}

internal class UnsupportedMediaException(cause: Exception) : IOException(cause)
internal class MediaExportException(cause: Exception) : IOException(cause)
