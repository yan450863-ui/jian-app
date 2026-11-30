package com.cookiejarapps.android.smartcookieweb.browser.shortcuts

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ShortcutEntity::class],
    version = 2
)
abstract class ShortcutDatabase : RoomDatabase() {
    abstract fun shortcutDao(): ShortcutDao

    companion object {
        @Volatile private var instance: ShortcutDatabase? = null

        fun get(context: Context): ShortcutDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ShortcutDatabase::class.java, "shortcut-database")
                .addMigrations(object : Migration(1, 2) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE shortcutentity ADD COLUMN title TEXT")
                    }
                }).build().also { instance = it }
        }
    }
}
