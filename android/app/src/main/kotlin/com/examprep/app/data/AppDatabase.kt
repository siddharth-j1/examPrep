package com.examprep.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Database(
    entities = [
        FolderEntity::class,
        DocumentEntity::class,
        QuestionEntity::class,
        AttemptEntity::class,
        TestSessionEntity::class,
        QuestionFts::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folders(): FolderDao
    abstract fun documents(): DocumentDao
    abstract fun questions(): QuestionDao
    abstract fun attempts(): AttemptDao
    abstract fun sessions(): SessionDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "examprep.db")
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys = ON") // deleting a folder cascades to its PDFs and questions
                    }
                })
                .addMigrations(MIGRATION_1_2)
                .build()

        /** v2: resumable tests + report-card title, and the full-text search index. SQL copied from schemas/2.json. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE `test_sessions` ADD COLUMN `title` TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE `test_sessions` ADD COLUMN `answers` TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE `test_sessions` ADD COLUMN `marked` TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE `test_sessions` ADD COLUMN `currentIndex` INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE `test_sessions` ADD COLUMN `timeSpentMs` TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE `test_sessions` ADD COLUMN `elapsedMs` INTEGER NOT NULL DEFAULT 0",
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `questions_fts` USING FTS4(`stem` TEXT NOT NULL, " +
                        "`options` TEXT NOT NULL, `sections` TEXT NOT NULL, tokenize=porter, content=`questions`)",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_BEFORE_UPDATE BEFORE UPDATE ON `questions` " +
                        "BEGIN DELETE FROM `questions_fts` WHERE `docid`=OLD.`rowid`; END",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_BEFORE_DELETE BEFORE DELETE ON `questions` " +
                        "BEGIN DELETE FROM `questions_fts` WHERE `docid`=OLD.`rowid`; END",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_AFTER_UPDATE AFTER UPDATE ON `questions` " +
                        "BEGIN INSERT INTO `questions_fts`(`docid`, `stem`, `options`, `sections`) " +
                        "VALUES (NEW.`rowid`, NEW.`stem`, NEW.`options`, NEW.`sections`); END",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_AFTER_INSERT AFTER INSERT ON `questions` " +
                        "BEGIN INSERT INTO `questions_fts`(`docid`, `stem`, `options`, `sections`) " +
                        "VALUES (NEW.`rowid`, NEW.`stem`, NEW.`options`, NEW.`sections`); END",
                    // Index the questions imported before v2.
                    "INSERT INTO `questions_fts`(`questions_fts`) VALUES ('rebuild')",
                ).forEach(db::execSQL)
            }
        }
    }
}

class Converters {
    private val strings = ListSerializer(String.serializer())
    private val longs = ListSerializer(Long.serializer())
    private val ints = ListSerializer(Int.serializer())
    private val map = MapSerializer(String.serializer(), String.serializer())

    @TypeConverter fun fromStrings(v: List<String>): String = Json.encodeToString(strings, v)
    @TypeConverter fun toStrings(v: String): List<String> = Json.decodeFromString(strings, v)
    @TypeConverter fun fromLongs(v: List<Long>): String = Json.encodeToString(longs, v)
    @TypeConverter fun toLongs(v: String): List<Long> = Json.decodeFromString(longs, v)
    @TypeConverter fun fromInts(v: List<Int>): String = Json.encodeToString(ints, v)
    @TypeConverter fun toInts(v: String): List<Int> = Json.decodeFromString(ints, v)
    @TypeConverter fun fromMap(v: Map<String, String>): String = Json.encodeToString(map, v)
    @TypeConverter fun toMap(v: String): Map<String, String> = Json.decodeFromString(map, v)
}
