package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.content.Context
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import java.io.IOException
import java.util.UUID
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.recover.RecoverableTab
import mozilla.components.browser.state.state.recover.toRecoverableTab
import okio.Buffer

internal class JianRecentlyClosed(
    read: () -> String? = { null },
    private val write: (String?) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val entries = decode(read()).toMutableList()

    @Synchronized
    fun remember(closed: List<TabSessionState>, taskTabId: String? = null): List<RecoverableTab> {
        val time = now()
        val newEntries = closed.asSequence()
            .filter { !it.content.private && it.canDuplicateTab(taskTabId) }
            .take(MAX_ENTRIES)
            .map { Entry(it.toRecoverableTab(), time) }
            .toList()
        if (newEntries.isEmpty()) return emptyList()
        val newIds = newEntries.mapTo(hashSetOf()) { it.tab.state.id }
        entries.removeAll { it.tab.state.id in newIds }
        entries.addAll(0, newEntries)
        if (entries.size > MAX_ENTRIES) entries.subList(MAX_ENTRIES, entries.size).clear()
        persist()
        return newEntries.map { it.tab }
    }

    @Synchronized
    fun snapshot(): List<RecoverableTab> = entries.map { it.tab }

    @Synchronized
    fun contains(tab: RecoverableTab): Boolean = entries.any { it.tab === tab }

    @Synchronized
    fun remove(tab: RecoverableTab) {
        if (entries.removeAll { it.tab === tab }) persist()
    }

    @Synchronized
    fun clearSince(time: Long) {
        if (entries.removeAll { it.closedAt >= time }) persist()
    }

    private fun persist() {
        val saved = entries.filter { it.tab.state.url.length <= MAX_URL_LENGTH }
        if (saved.isEmpty()) {
            write(null)
            return
        }
        val buffer = Buffer()
        JsonWriter.of(buffer).use { json ->
            json.beginObject().name("schema").value(1).name("entries").beginArray()
            for ((tab, closedAt) in saved) {
                json.beginObject()
                    .name("url").value(tab.state.url)
                    .name("title").value(tab.state.title.take(MAX_TITLE_LENGTH))
                    .name("closedAt").value(closedAt)
                    .endObject()
            }
            json.endArray().endObject()
        }
        write(buffer.readUtf8())
    }

    private data class Entry(val tab: RecoverableTab, val closedAt: Long)

    companion object {
        private const val MAX_ENTRIES = 20
        private const val MAX_URL_LENGTH = 32_768
        private const val MAX_TITLE_LENGTH = 4_096
        private const val MAX_SAVED_LENGTH = MAX_ENTRIES * (MAX_URL_LENGTH + MAX_TITLE_LENGTH) * 6 + 4_096

        fun create(context: Context): JianRecentlyClosed {
            val preferences = context.getSharedPreferences("jian_recently_closed", Context.MODE_PRIVATE)
            return JianRecentlyClosed(
                read = { preferences.getString("entries", null) },
                write = { value ->
                    preferences.edit().apply {
                        if (value == null) remove("entries") else putString("entries", value)
                    }.apply()
                },
            )
        }

        private fun decode(saved: String?): List<Entry> {
            if (saved == null || saved.length > MAX_SAVED_LENGTH) return emptyList()
            return try {
                JsonReader.of(Buffer().writeUtf8(saved)).use { json ->
                    val root = json.readJsonValue() as? Map<*, *> ?: return emptyList()
                    if (json.peek() != JsonReader.Token.END_DOCUMENT || root["schema"] != 1.0) return emptyList()
                    val records = root["entries"] as? List<*> ?: return emptyList()
                    records.asSequence().mapNotNull { value ->
                        val record = value as? Map<*, *> ?: return@mapNotNull null
                        val url = record["url"] as? String ?: return@mapNotNull null
                        if (url.length > MAX_URL_LENGTH) return@mapNotNull null
                        val title = record["title"] as? String ?: return@mapNotNull null
                        val time = record["closedAt"] as? Double ?: return@mapNotNull null
                        val closedAt = time.toLong()
                        if (closedAt < 0 || time != closedAt.toDouble()) return@mapNotNull null
                        val tab = TabSessionState(
                            id = UUID.randomUUID().toString(),
                            content = ContentState(url, title = title.take(MAX_TITLE_LENGTH)),
                        )
                        if (tab.canDuplicateTab(null)) Entry(tab.toRecoverableTab(), closedAt) else null
                    }.take(MAX_ENTRIES).toList()
                }
            } catch (_: IOException) {
                emptyList()
            } catch (_: JsonDataException) {
                emptyList()
            } catch (_: IllegalArgumentException) {
                emptyList()
            }
        }
    }
}
