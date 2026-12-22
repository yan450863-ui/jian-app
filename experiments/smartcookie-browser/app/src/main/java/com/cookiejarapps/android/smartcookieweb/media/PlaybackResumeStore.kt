package com.cookiejarapps.android.smartcookieweb.media

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest

internal object PlaybackResumeStore {
    data class Point(val positionMs: Long)

    private const val STORE = "jian_video_resume"
    private const val DATA = "entries"
    private const val MAX_ENTRIES = 24
    private const val MIN_POSITION_MS = 30_000L
    private const val END_MARGIN_MS = 12_000L

    private fun key(url: String): String = MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun data(context: Context) = JSONObject(
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(DATA, "{}") ?: "{}",
    )

    fun find(context: Context, url: String): Point? {
        val entries = data(context)
        val point = entries.optJSONObject(key(url)) ?: return null
        val position = point.optLong("position")
        val updated = point.optLong("updated")
        if (position < MIN_POSITION_MS || updated <= 0 || System.currentTimeMillis() - updated !in 0..30L * 24 * 60 * 60 * 1000) {
            entries.remove(key(url))
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString(DATA, entries.toString()).apply()
            return null
        }
        return Point(position)
    }

    fun save(context: Context, url: String, positionMs: Long, durationMs: Long) {
        val entries = data(context)
        val id = key(url)
        if (durationMs > 0 && durationMs - positionMs <= END_MARGIN_MS) {
            entries.remove(id)
        } else if (positionMs >= MIN_POSITION_MS) {
            entries.put(id, JSONObject().put("position", positionMs).put("updated", System.currentTimeMillis()))
            while (entries.length() > MAX_ENTRIES) {
                val oldest = entries.keys().asSequence().minByOrNull { entries.optJSONObject(it)?.optLong("updated") ?: 0L }
                    ?: break
                entries.remove(oldest)
            }
        }
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString(DATA, entries.toString()).apply()
    }

    fun clear(context: Context, url: String) {
        val entries = data(context)
        entries.remove(key(url))
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString(DATA, entries.toString()).apply()
    }
}
