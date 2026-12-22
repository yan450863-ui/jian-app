// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.cookiejarapps.android.smartcookieweb.downloads.ac.ResumePolicy
import com.cookiejarapps.android.smartcookieweb.ext.components
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal fun mediaDigest(bytes: ByteArray): String =
    android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes), android.util.Base64.NO_WRAP)

internal fun mediaKey(url: String, referrer: String?, playlist: String = ""): String =
    mediaDigest("$playlist\n${referrer.orEmpty()}\n$url".toByteArray())

/** The index and bytes are session-only. Durable download parts live outside this directory. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object PreviewCache {
    const val LIMIT = 2L * 1024 * 1024 * 1024
    private const val DIRECTORY = "jian-media-preview"
    private var cache: SimpleCache? = null
    private var initialized = false
    private val tags = ConcurrentHashMap<String, String>()
    private val generation = AtomicLong()

    fun install(app: Application) {
        app.components.applicationScope.launch(Dispatchers.IO) { initialize(app) }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private val activities = mutableSetOf<Activity>()
            override fun onActivityCreated(activity: Activity, state: Bundle?) { activities.add(activity) }
            override fun onActivityDestroyed(activity: Activity) {
                activities.remove(activity)
                if (activities.isEmpty() && activity.isFinishing && !activity.isChangingConfigurations) clear(app)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
    }

    @Synchronized private fun initialize(context: Context) {
        if (initialized) return
        val directory = File(context.cacheDir, DIRECTORY)
        if (directory.exists()) SimpleCache.delete(directory, null)
        initialized = true
    }

    @Synchronized private fun store(context: Context): SimpleCache {
        initialize(context)
        // The file index stays in the same disposable directory as the media.
        @Suppress("DEPRECATION")
        return cache ?: SimpleCache(File(context.cacheDir, DIRECTORY), LeastRecentlyUsedCacheEvictor(LIMIT))
            .also { cache = it }
    }

    fun watch(activity: Activity) {
        // A started, non-sticky service receives onTaskRemoved even while the UI is stopped.
        runCatching { activity.startService(Intent(activity, PreviewCleanupService::class.java)) }
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        val ended = generation.getAndIncrement()
        tags.clear()
        app.components.applicationScope.launch(Dispatchers.IO) {
            val current = synchronized(this@PreviewCache) { cache } ?: return@launch
            current.keys.filter { it.substringBefore(':').toLongOrNull()?.let { id -> id <= ended } == true }
                .forEach(current::removeResource)
        }
    }

    data class Hit(val input: InputStream, val length: Long, val total: Long, val tag: String?)

    /** Read only committed spans. Never wait for a paused player's unbounded HTTP request. */
    fun read(resource: String, offset: Long = 0, length: Long = -1, prefix: Boolean = false): Hit? {
        val key = "${generation.get()}:$resource"
        val current = synchronized(this) { cache } ?: return null
        val total = ContentMetadata.getContentLength(current.getContentMetadata(key))
        val wanted = if (length >= 0) length else total - offset
        if (wanted <= 0) return null
        val available = current.getCachedLength(key, offset, wanted)
        val tag = tags[key]
        if (available <= 0 || (available != wanted && (!prefix || tag == null))) return null
        val source = CacheDataSource.Factory().setCache(current).setCacheWriteDataSinkFactory(null).createDataSource()
        val spec = DataSpec.Builder().setUri(Uri.EMPTY).setKey(key).setPosition(offset).setLength(available).build()
        val stream = DataSourceInputStream(source, spec)
        return try {
            stream.open()
            Hit(stream, available, total, tag)
        } catch (_: IOException) {
            stream.close()
            null
        }
    }

    fun playback(context: Context, upstream: DefaultHttpDataSource, resource: String, onSize: (Long) -> Unit): DataSource {
        val current = store(context)
        val session = generation.get()
        val key = "$session:$resource"
        fun refresh() = onSize(current.getCachedBytes(key, 0, -1))
        refresh()
        val sink = object : DataSink {
            var writer: CacheDataSink? = null
            var pending = 0L
            override fun open(dataSpec: DataSpec) {
                if (generation.get() != session) return
                val headers = upstream.responseHeaders
                if (headers.entries.any { (name, values) -> name.equals("Cache-Control", true) &&
                        values.any { it.contains("no-store", true) } }) return
                val tag = headers.entries.firstOrNull { it.key.equals("ETag", true) }?.value?.singleOrNull()
                val previous = tags[key]
                if (previous != null && previous != tag) {
                    current.removeResource(key)
                    tags.remove(key)
                    throw IOException("Video source changed")
                }
                if (tag != null && ResumePolicy.strongTag(tag)) tags[key] = tag else tags.remove(key)
                pending = 0L
                writer = CacheDataSink(current, 512L * 1024).also {
                    it.open(dataSpec.buildUpon().setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
                }
            }
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                val active = writer ?: return
                if (generation.get() != session) { close(); return }
                active.write(buffer, offset, length)
                pending += length
                if (pending >= 512 * 1024) { refresh(); pending = 0L }
            }
            override fun close() {
                writer?.close()
                writer = null
                if (generation.get() != session) current.removeResource(key)
                refresh()
            }
        }
        return CacheDataSource.Factory().setCache(current).setCacheKeyFactory { key }
            .setUpstreamDataSourceFactory { upstream }.setCacheWriteDataSinkFactory { sink }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
    }
}

class PreviewCleanupService : Service() {
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    override fun onTaskRemoved(rootIntent: Intent?) {
        PreviewCache.clear(this)
        stopSelf()
    }
}
