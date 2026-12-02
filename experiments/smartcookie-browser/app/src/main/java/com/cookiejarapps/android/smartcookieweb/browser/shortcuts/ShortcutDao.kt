package com.cookiejarapps.android.smartcookieweb.browser.shortcuts

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ShortcutDao {
    @Query("SELECT * FROM shortcutentity ORDER BY uid")
    fun observeAll(): Flow<List<ShortcutEntity>>

    @Query("SELECT * FROM shortcutentity WHERE uid IN (:shortcutIds)")
    fun loadAllByIds(shortcutIds: IntArray): List<ShortcutEntity>

    @Query("SELECT * FROM shortcutentity WHERE url LIKE :urlFind LIMIT 1")
    fun findByUrl(urlFind: String): ShortcutEntity

    @Query("SELECT EXISTS(SELECT 1 FROM shortcutentity WHERE url = :url)")
    fun containsUrl(url: String): Boolean

    @Transaction
    fun insertIfAbsent(item: ShortcutEntity): Boolean {
        val url = item.url ?: return false
        if (containsUrl(url)) return false
        insertAll(item)
        return true
    }

    @Update
    fun update(item: ShortcutEntity): Int

    @Insert
    fun insertAll(vararg item: ShortcutEntity)

    @Delete
    fun delete(item: ShortcutEntity)
}
