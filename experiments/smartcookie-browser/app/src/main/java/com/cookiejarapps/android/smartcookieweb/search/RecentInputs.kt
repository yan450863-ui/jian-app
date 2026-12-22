package com.cookiejarapps.android.smartcookieweb.search

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal object RecentInputs {
    private fun storage(context: Context) = context.getSharedPreferences("jian_recent_inputs", Context.MODE_PRIVATE)
    private fun read(context: Context): List<JSONObject> {
        val data = runCatching { JSONArray(storage(context).getString("items", "[]")) }.getOrNull() ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it) }
    }
    private fun save(context: Context, rows: List<JSONObject>) {
        storage(context).edit().putString("items", JSONArray(rows).toString()).apply()
    }
    fun items(context: Context) = read(context).map { it.getString("input") }
    fun add(context: Context, raw: String) {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 2048) return
        val uri = android.net.Uri.parse(value)
        if (uri.userInfo != null || (uri.scheme != null && uri.scheme !in listOf("http", "https"))) return
        val entry = JSONObject().put("input", value).put("time", System.currentTimeMillis())
        save(context, listOf(entry) + read(context).filterNot { it.optString("input") == value }.take(9))
    }
    fun clearSince(context: Context, time: Long) = save(context, read(context).filter { it.optLong("time") < time })
}
