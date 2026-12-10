package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.Book
import com.example.data.model.LogEntry
import org.json.JSONArray

class NookTypeConverters {
    @TypeConverter
    fun fromStringList(list: List<String>?): String {
        val array = JSONArray()
        list?.forEach { if (it.isNotBlank()) array.put(it) }
        return array.toString()
    }

    @TypeConverter
    fun toStringList(value: String?): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return try {
            val trimmed = value.trim()
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                buildList {
                    for (i in 0 until array.length()) {
                        val item = array.optString(i, "")
                        if (item.isNotBlank()) add(item)
                    }
                }
            } else {
                listOf(trimmed)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

@Database(entities = [Book::class, LogEntry::class], version = 3, exportSchema = false)
@TypeConverters(NookTypeConverters::class)
abstract class NookDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun logEntryDao(): LogEntryDao

    companion object {
        @Volatile
        private var INSTANCE: NookDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN rating REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE log_entries ADD COLUMN imagePaths TEXT NOT NULL DEFAULT '[]'")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE log_entries ADD COLUMN pdfPaths TEXT NOT NULL DEFAULT '[]'")
            }
        }

        fun getDatabase(context: Context): NookDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    NookDatabase::class.java,
                    "nook_reading_log.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
