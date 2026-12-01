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

internal class OfflineLibrary(context: Context) : SQLiteOpenHelper(context, "jian_offline.db", null, 1) {
    data class Entry(val id: Long, val url: String, val title: String)
    data class Article(val entry: Entry, val html: String)
    sealed interface Saved {
        data class ArticleId(val id: Long) : Saved
        data object Empty : Saved
        data object SpaceLimit : Saved
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE article (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL UNIQUE, " +
            "title TEXT NOT NULL, html TEXT NOT NULL, saved INTEGER NOT NULL, bytes INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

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
            val values = ContentValues().apply {
                put("url", url)
                put("title", title.trim().take(300).ifBlank { url.take(300) })
                put("html", content)
                put("bytes", length)
                put("saved", System.currentTimeMillis())
            }
            val args = arrayOf(url)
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
        readableDatabase.rawQuery("SELECT id,url,title FROM article ORDER BY saved DESC,id DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val row = Entry(rows.getLong(0), rows.getString(1), rows.getString(2))
                    val haystack = (row.title + " " + row.url).lowercase(Locale.ROOT)
                    if (words.all(haystack::contains)) add(row)
                }
            }
        }
    }

    suspend fun load(id: Long): Article? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT id,url,title,html FROM article WHERE id = ?", arrayOf(id.toString())).use { rows ->
            if (rows.moveToFirst()) Article(Entry(rows.getLong(0), rows.getString(1), rows.getString(2)), rows.getString(3))
            else null
        }
    }

    suspend fun delete(id: Long): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("article", "id = ?", arrayOf(id.toString())) == 1
    }
}
