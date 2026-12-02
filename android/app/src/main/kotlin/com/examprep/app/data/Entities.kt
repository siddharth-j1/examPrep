package com.examprep.app.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

object DocStatus {
    const val IMPORTING = "IMPORTING"
    const val READY = "READY"
    const val FAILED = "FAILED"
}

object QStatus {
    const val ACCEPTED = "ACCEPTED" // in the practice pool
    const val PENDING = "PENDING"   // parser flagged it; waiting for review
    const val REJECTED = "REJECTED"
}

object AttemptMode {
    const val QUICK = "QUICK"
    const val TEST = "TEST"
}

/**
 * An exam being prepared for ("NEET-PG 2027", "INI-CET Nov"). Everything else (folders → PDFs →
 * questions → attempts, and tests) belongs to one exam; switching exams switches the whole app.
 */
@Entity(tableName = "exams")
data class ExamEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** [ExamPreset] name the exam was created from (for its notes and subject list). */
    val preset: String,
    val marksCorrect: Double,
    /** Negative or zero: −1.0 for NEET-PG, −1/3 for INI-CET. */
    val marksWrong: Double,
    val marksSkipped: Double = 0.0,
    /** A full paper: number of questions and minutes. */
    val paperQuestions: Int,
    val paperMinutes: Int,
    val optionsPerQuestion: Int = 4,
    /** Exam day (local midnight, ms), or null. */
    val examDate: Long? = null,
    /** Medical related-terms search (bones → osteo…, fracture…). */
    val relatedTerms: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    /** Seconds per question at exam pace. */
    val secondsPerQuestion: Int get() = if (paperQuestions <= 0) 60 else (paperMinutes * 60 / paperQuestions).coerceAtLeast(10)
}

/** A subject folder. Locked folders are browsable but never used for practice or tests. */
@Entity(
    tableName = "folders",
    foreignKeys = [ForeignKey(ExamEntity::class, ["id"], ["examId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("examId")],
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val examId: Long,
    val name: String,
    val locked: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "documents",
    foreignKeys = [ForeignKey(FolderEntity::class, ["id"], ["folderId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("folderId"), Index("sha256")],
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val displayName: String,
    /** File name inside filesDir/pdfs. */
    val fileName: String,
    val sha256: String = "",
    val pageCount: Int = 0,
    val status: String = DocStatus.IMPORTING,
    val error: String? = null,
    val locked: Boolean = false,
    val importedAt: Long = System.currentTimeMillis(),
    /** Where the PDF was picked from (kept readable), so an import can resume after the app is closed. */
    val sourceUri: String? = null,
    /** How many times reading was started; a PDF that keeps stopping the app is given up after a few. */
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
)

@Entity(
    tableName = "questions",
    foreignKeys = [ForeignKey(DocumentEntity::class, ["id"], ["documentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("documentId"), Index("status"), Index("folderId")],
)
data class QuestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val number: Int,
    val page: Int,
    val stem: String,
    val options: List<String>,
    /** Kept as a column so SQL can check that the answer index is valid. */
    val optionCount: Int = options.size,
    val answerIndex: Int?,
    val sections: Map<String, String>,
    val flags: List<String>,
    val status: String,
    /** Pictures of the question, as paths under filesDir/images ("12/img_3.jpg"). */
    @ColumnInfo(defaultValue = "[]") val images: List<String> = emptyList(),
    /** Pictures inside the explanation. */
    @ColumnInfo(defaultValue = "[]") val explanationImages: List<String> = emptyList(),
    /** Tags read from the PDF: "subject" (heading), "topic", "chapter", "year"… */
    @ColumnInfo(defaultValue = "{}") val meta: Map<String, String> = emptyMap(),
    /** The answer exactly as the PDF wrote it, shown when reviewing. */
    val answerText: String? = null,
    /** Topic tag: from the PDF ("Topic: Larynx") or set by the user. Searchable. */
    val topic: String? = null,
    /** Subject folder the user moved this question to; null = the folder of its PDF. */
    val folderId: Long? = null,
    /** Corrected by the user: re-reading the PDF keeps these questions as they are. */
    @ColumnInfo(defaultValue = "0") val edited: Boolean = false,
    /** Per option, its picture ("" = none) when options are pictures; empty when no option has one. */
    @ColumnInfo(defaultValue = "[]") val optionImages: List<String> = emptyList(),
    /** Where the question is in the PDF: from [page]/[y] to [endPage]/[endY], across [x0]..[x1]. */
    @ColumnInfo(defaultValue = "0") val y: Float = 0f,
    @ColumnInfo(defaultValue = "0") val endPage: Int = 0,
    @ColumnInfo(defaultValue = "1") val endY: Float = 1f,
    @ColumnInfo(defaultValue = "0") val x0: Float = 0f,
    @ColumnInfo(defaultValue = "1") val x1: Float = 1f,
)

@Entity(
    tableName = "attempts",
    foreignKeys = [ForeignKey(QuestionEntity::class, ["id"], ["questionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("questionId"), Index("sessionId"), Index("at")],
)
data class AttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Long,
    /** Test session, or null for the quick-question screen. */
    val sessionId: Long?,
    val mode: String,
    /** Null means skipped (tests only). */
    val chosenIndex: Int?,
    val correct: Boolean,
    val timeMs: Long,
    val at: Long = System.currentTimeMillis(),
)

/**
 * A test. endedAt == null means it's in progress (paused whenever it isn't on screen); its answers,
 * marks, position and clock are saved here as the student goes, so it can be resumed later.
 */
@Entity(tableName = "test_sessions", indices = [Index("examId")])
data class TestSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val examId: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val questionIds: List<Long>,
    /** Null = untimed. */
    val timeLimitSec: Int?,
    val marksCorrect: Double,
    val marksWrong: Double,
    @ColumnInfo(defaultValue = "0") val marksSkipped: Double = 0.0,
    // ---- added in schema v2 ----
    /** "PYQ 2026 · bones" — what the test was drawn from. */
    @ColumnInfo(defaultValue = "") val title: String = "",
    /** Chosen option per question index, -1 = unanswered (in-progress state). */
    @ColumnInfo(defaultValue = "[]") val answers: List<Int> = emptyList(),
    /** Question indexes marked for review. */
    @ColumnInfo(defaultValue = "[]") val marked: List<Int> = emptyList(),
    @ColumnInfo(defaultValue = "0") val currentIndex: Int = 0,
    /** Time spent per question index. */
    @ColumnInfo(defaultValue = "[]") val timeSpentMs: List<Long> = emptyList(),
    /** Active time used so far; the clock stops while the test is paused. */
    @ColumnInfo(defaultValue = "0") val elapsedMs: Long = 0,
) {
    /** Time actually spent on the test (tests from before v2 fall back to wall-clock time). */
    val activeMs: Long get() = if (elapsedMs > 0) elapsedMs else (endedAt ?: startedAt) - startedAt
}

/** Full-text index over questions (kept in sync by Room triggers). Porter stemming: "bones" finds "bone". */
@Fts4(contentEntity = QuestionEntity::class, tokenizer = FtsOptions.TOKENIZER_PORTER)
@Entity(tableName = "questions_fts")
data class QuestionFts(
    val stem: String,
    val options: String,
    val sections: String,
    val topic: String?,
)

// ---- query results ----

data class FolderWithCounts(
    @Embedded val folder: FolderEntity,
    val docCount: Int,
    val questionCount: Int,
)

data class DocumentWithCounts(
    @Embedded val doc: DocumentEntity,
    val accepted: Int,
    val pending: Int,
)

data class PoolQuestion(
    @Embedded val question: QuestionEntity,
    val docName: String,
    val folderName: String,
)

data class FolderPoolCount(
    val folderId: Long,
    val folderName: String,
    val count: Int,
)

data class Score(val total: Int = 0, val correct: Int = 0) {
    /** Accuracy 0..1, or null before any answers. */
    val accuracy: Float? get() = if (total == 0) null else correct.toFloat() / total
}

/** A question with where it lives: its PDF, and the subject folder it is filed under. */
data class QuestionDetail(
    @Embedded val question: QuestionEntity,
    val docName: String,
    val docFileName: String,
    val docFolderId: Long,
    val placeFolderId: Long,
    val placeFolderName: String,
)

data class SearchHit(
    @Embedded val question: QuestionEntity,
    val docName: String,
    val folderName: String,
    /** The folder or the PDF is locked, so this question isn't used in practice/tests. */
    val locked: Boolean,
)

/** One finished test, with totals from its attempts. */
data class TestSummary(
    val id: Long,
    val title: String,
    val startedAt: Long,
    val endedAt: Long,
    val elapsedMs: Long,
    val marksCorrect: Double,
    val marksWrong: Double,
    val marksSkipped: Double,
    val total: Int,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
) {
    val score: Double get() = correct * marksCorrect + wrong * marksWrong + skipped * marksSkipped
    val maxScore: Double get() = total * marksCorrect
    /** Score as a share of the maximum; can be negative with negative marking. */
    val scorePct: Float get() = if (maxScore <= 0.0) 0f else (score / maxScore).toFloat()
    val activeMs: Long get() = if (elapsedMs > 0) elapsedMs else endedAt - startedAt
}

data class DayCount(val day: Long, val count: Int)

data class FolderAccuracy(val name: String, val total: Int, val correct: Int)

/** An exam with what's in it, for the Exams screen. */
data class ExamSummary(
    @Embedded val exam: ExamEntity,
    val folderCount: Int,
    val questionCount: Int,
    val lastStudied: Long?,
)
