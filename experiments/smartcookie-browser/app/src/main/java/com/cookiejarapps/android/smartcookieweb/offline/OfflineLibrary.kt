// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.offline

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private const val ARTICLE_REVISION_MATCH = "id = ? AND saved = ?"

internal class OfflineLibrary(context: Context) : SQLiteOpenHelper(context, "jian_offline.db", null, 2) {
    data class Entry(val id: Long, val url: String, val title: String, val position: Int, val revision: Long)
    data class Article(val entry: Entry, val html: String)
    private val readingIo = Dispatchers.IO.limitedParallelism(1)
    sealed interface Saved {
        data class ArticleId(val id: Long) : Saved
        data object Empty : Saved
        data object SpaceLimit : Saved
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE article (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL UNIQUE, " +
            "title TEXT NOT NULL, html TEXT NOT NULL, saved INTEGER NOT NULL, bytes INTEGER NOT NULL, " +
            "reading_position INTEGER NOT NULL DEFAULT 0)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE article ADD COLUMN reading_position INTEGER NOT NULL DEFAULT 0")
    }

    suspend fun save(url: String, title: String, html: String): Saved = withContext(Dispatchers.IO) {
        val content = OfflineArticleHtml.sanitize(html) ?: return@withContext Saved.Empty
        val length = content.toByteArray(Charsets.UTF_8).size
        val db = writableDatabase
        db.beginTransaction()
        try {
            val totals = db.rawQuery("SELECT COUNT(*), COALESCE(SUM(bytes), 0) FROM article WHERE url != ?", arrayOf(url))
                .use { rows -> rows.moveToFirst(); rows.getInt(0) to rows.getLong(1) }
            if (totals.first >= 200 || totals.second + length > 64L * 1024L * 1024L) {
                return@withContext Saved.SpaceLimit
            }
            val args = arrayOf(url)
            val revision = db.rawQuery("SELECT saved FROM article WHERE url = ?", args).use { rows ->
                maxOf(System.currentTimeMillis(), if (rows.moveToFirst()) rows.getLong(0) + 1 else 0)
            }
            val values = ContentValues().apply {
                put("url", url)
                put("title", title.trim().take(300).ifBlank { url.take(300) })
                put("html", content)
                put("bytes", length)
                put("saved", revision)
                put("reading_position", 0)
            }
            val id = if (db.update("article", values, "url = ?", args) == 0) {
                db.insertOrThrow("article", null, values)
            } else {
                DatabaseUtils.longForQuery(db, "SELECT id FROM article WHERE url = ?", args)
            }
            db.setTransactionSuccessful()
            Saved.ArticleId(id)
        } finally {
            db.endTransaction()
        }
    }

    suspend fun entries(query: String): List<Entry> = withContext(Dispatchers.IO) {
        val words = query.lowercase(Locale.ROOT).trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        readableDatabase.rawQuery("SELECT id,url,title,reading_position,saved FROM article ORDER BY saved DESC,id DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val row = Entry(rows.getLong(0), rows.getString(1), rows.getString(2), rows.getInt(3), rows.getLong(4))
                    val haystack = (row.title + " " + row.url).lowercase(Locale.ROOT)
                    if (words.all(haystack::contains)) add(row)
                }
            }
        }
    }

    suspend fun load(id: Long): Article? = withContext(readingIo) {
        readableDatabase.rawQuery("SELECT id,url,title,html,saved,reading_position FROM article WHERE id = ?",
            arrayOf(id.toString())).use { rows ->
            if (rows.moveToFirst()) Article(Entry(rows.getLong(0), rows.getString(1), rows.getString(2), rows.getInt(5),
                rows.getLong(4)), rows.getString(3))
            else null
        }
    }

    suspend fun findIdByUrl(url: String): Long? = withContext(readingIo) {
        readableDatabase.rawQuery("SELECT id FROM article WHERE url = ?", arrayOf(url)).use { rows ->
            if (rows.moveToFirst()) rows.getLong(0) else null
        }
    }

    suspend fun savePosition(id: Long, revision: Long, position: Int) = withContext(readingIo) {
        val update = ContentValues().apply { put("reading_position", position) }
        writableDatabase.update("article", update, ARTICLE_REVISION_MATCH, arrayOf(id.toString(), revision.toString()))
    }

    suspend fun delete(entry: Entry): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("article", ARTICLE_REVISION_MATCH, arrayOf(entry.id.toString(), entry.revision.toString())) == 1
    }
}
