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
        ExamEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun exams(): ExamDao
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
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()

        /**
         * v5: where each question is in its PDF (for the original snippet in review), option pictures,
         * and the import queue (picked file's address, read attempts). Columns only. From schemas/5.json.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE `documents` ADD COLUMN `sourceUri` TEXT",
                    "ALTER TABLE `documents` ADD COLUMN `attempts` INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE `questions` ADD COLUMN `optionImages` TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE `questions` ADD COLUMN `y` REAL NOT NULL DEFAULT 0",
                    "ALTER TABLE `questions` ADD COLUMN `endPage` INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE `questions` ADD COLUMN `endY` REAL NOT NULL DEFAULT 1",
                    "ALTER TABLE `questions` ADD COLUMN `x0` REAL NOT NULL DEFAULT 0",
                    "ALTER TABLE `questions` ADD COLUMN `x1` REAL NOT NULL DEFAULT 1",
                ).forEach(db::execSQL)
            }
        }

        /**
         * v4: question pictures, PDF tags (subject/topic…), the PDF's own answer text, user filing
         * (folder + topic) and edits. Only columns are added; the search index is rebuilt with the
         * topic in it. SQL copied from schemas/4.json.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE `questions` ADD COLUMN `images` TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE `questions` ADD COLUMN `explanationImages` TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE `questions` ADD COLUMN `meta` TEXT NOT NULL DEFAULT '{}'",
                    "ALTER TABLE `questions` ADD COLUMN `answerText` TEXT",
                    "ALTER TABLE `questions` ADD COLUMN `topic` TEXT",
                    "ALTER TABLE `questions` ADD COLUMN `folderId` INTEGER",
                    "ALTER TABLE `questions` ADD COLUMN `edited` INTEGER NOT NULL DEFAULT 0",
                    "CREATE INDEX IF NOT EXISTS `index_questions_folderId` ON `questions` (`folderId`)",

                    "DROP TRIGGER IF EXISTS room_fts_content_sync_questions_fts_BEFORE_UPDATE",
                    "DROP TRIGGER IF EXISTS room_fts_content_sync_questions_fts_BEFORE_DELETE",
                    "DROP TRIGGER IF EXISTS room_fts_content_sync_questions_fts_AFTER_UPDATE",
                    "DROP TRIGGER IF EXISTS room_fts_content_sync_questions_fts_AFTER_INSERT",
                    "DROP TABLE IF EXISTS `questions_fts`",
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `questions_fts` USING FTS4(`stem` TEXT NOT NULL, `options` TEXT NOT NULL, " +
                        "`sections` TEXT NOT NULL, `topic` TEXT, tokenize=porter, content=`questions`)",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_BEFORE_UPDATE BEFORE UPDATE ON `questions` " +
                        "BEGIN DELETE FROM `questions_fts` WHERE `docid`=OLD.`rowid`; END",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_BEFORE_DELETE BEFORE DELETE ON `questions` " +
                        "BEGIN DELETE FROM `questions_fts` WHERE `docid`=OLD.`rowid`; END",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_AFTER_UPDATE AFTER UPDATE ON `questions` " +
                        "BEGIN INSERT INTO `questions_fts`(`docid`, `stem`, `options`, `sections`, `topic`) " +
                        "VALUES (NEW.`rowid`, NEW.`stem`, NEW.`options`, NEW.`sections`, NEW.`topic`); END",
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_questions_fts_AFTER_INSERT AFTER INSERT ON `questions` " +
                        "BEGIN INSERT INTO `questions_fts`(`docid`, `stem`, `options`, `sections`, `topic`) " +
                        "VALUES (NEW.`rowid`, NEW.`stem`, NEW.`options`, NEW.`sections`, NEW.`topic`); END",
                    "INSERT INTO `questions_fts`(`questions_fts`) VALUES ('rebuild')",
                ).forEach(db::execSQL)
            }
        }

        /**
         * v3: exams. Existing folders and tests move into a "NEET-PG" exam (id 1); test marks become
         * decimals (INI-CET's −1/3). SQLite can't change column types, so folders and test_sessions are
         * rebuilt (create new → copy → drop → rename). SQL copied from schemas/3.json.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Dropping `folders` with foreign keys enforced would cascade-delete every PDF and question.
                // Room only turns them on after migrations; refuse to continue if that ever changes.
                db.query("PRAGMA foreign_keys").use { c ->
                    check(c.moveToFirst() && c.getInt(0) == 0) { "foreign_keys must be OFF during migration 2→3" }
                }
                val now = System.currentTimeMillis()
                listOf(
                    "CREATE TABLE IF NOT EXISTS `exams` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`preset` TEXT NOT NULL, `marksCorrect` REAL NOT NULL, `marksWrong` REAL NOT NULL, `marksSkipped` REAL NOT NULL, " +
                        "`paperQuestions` INTEGER NOT NULL, `paperMinutes` INTEGER NOT NULL, `optionsPerQuestion` INTEGER NOT NULL, " +
                        "`examDate` INTEGER, `relatedTerms` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
                    "INSERT INTO `exams` (`id`, `name`, `preset`, `marksCorrect`, `marksWrong`, `marksSkipped`, `paperQuestions`, " +
                        "`paperMinutes`, `optionsPerQuestion`, `examDate`, `relatedTerms`, `createdAt`) " +
                        "VALUES (1, 'NEET-PG', 'NEET_PG', 4.0, -1.0, 0.0, 180, 210, 4, NULL, 1, $now)",

                    "CREATE TABLE IF NOT EXISTS `folders_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `examId` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, `locked` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`examId`) REFERENCES `exams`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                    "INSERT INTO `folders_new` (`id`, `examId`, `name`, `locked`, `createdAt`) " +
                        "SELECT `id`, 1, `name`, `locked`, `createdAt` FROM `folders`",
                    "DROP TABLE `folders`",
                    "ALTER TABLE `folders_new` RENAME TO `folders`",
                    "CREATE INDEX IF NOT EXISTS `index_folders_examId` ON `folders` (`examId`)",

                    "CREATE TABLE IF NOT EXISTS `test_sessions_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `examId` INTEGER NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, `endedAt` INTEGER, `questionIds` TEXT NOT NULL, `timeLimitSec` INTEGER, " +
                        "`marksCorrect` REAL NOT NULL, `marksWrong` REAL NOT NULL, `marksSkipped` REAL NOT NULL DEFAULT 0, " +
                        "`title` TEXT NOT NULL DEFAULT '', `answers` TEXT NOT NULL DEFAULT '[]', `marked` TEXT NOT NULL DEFAULT '[]', " +
                        "`currentIndex` INTEGER NOT NULL DEFAULT 0, `timeSpentMs` TEXT NOT NULL DEFAULT '[]', `elapsedMs` INTEGER NOT NULL DEFAULT 0)",
                    "INSERT INTO `test_sessions_new` (`id`, `examId`, `startedAt`, `endedAt`, `questionIds`, `timeLimitSec`, `marksCorrect`, " +
                        "`marksWrong`, `marksSkipped`, `title`, `answers`, `marked`, `currentIndex`, `timeSpentMs`, `elapsedMs`) " +
                        "SELECT `id`, 1, `startedAt`, `endedAt`, `questionIds`, `timeLimitSec`, `marksCorrect`, `marksWrong`, 0, " +
                        "`title`, `answers`, `marked`, `currentIndex`, `timeSpentMs`, `elapsedMs` FROM `test_sessions`",
                    "DROP TABLE `test_sessions`",
                    "ALTER TABLE `test_sessions_new` RENAME TO `test_sessions`",
                    "CREATE INDEX IF NOT EXISTS `index_test_sessions_examId` ON `test_sessions` (`examId`)",
                ).forEach(db::execSQL)
            }
        }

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
