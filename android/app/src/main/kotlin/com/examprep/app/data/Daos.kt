package com.examprep.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Questions that may be served in the active exam: accepted, valid answer, imported, and not locked
 * at folder or PDF level. Every query using it takes an :examId parameter.
 * A question's folder is the one the user filed it under, else its PDF's folder.
 */
private const val POOL = """
    FROM questions q
    JOIN documents d ON q.documentId = d.id
    JOIN folders f ON f.id = COALESCE(q.folderId, d.folderId)
    WHERE f.examId = :examId AND q.status = 'ACCEPTED'
      AND q.answerIndex IS NOT NULL AND q.answerIndex < q.optionCount
      AND d.status = 'READY' AND d.locked = 0 AND f.locked = 0
"""

/** Restricts to questions whose text matches an FTS4 expression built by TopicSearch. */
private const val MATCHES = "q.id IN (SELECT rowid FROM questions_fts WHERE questions_fts MATCH :match)"

/** Attempts on questions that belong to the exam :examId. */
private const val EXAM_ATTEMPTS = """
    FROM attempts a
    JOIN questions q ON a.questionId = q.id
    JOIN documents d ON q.documentId = d.id
    JOIN folders f ON f.id = COALESCE(q.folderId, d.folderId)
    WHERE f.examId = :examId
"""

@Dao
interface ExamDao {
    @Insert
    suspend fun insert(exam: ExamEntity): Long

    @Update
    suspend fun update(exam: ExamEntity)

    @Query("DELETE FROM exams WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM exams ORDER BY createdAt")
    fun observeAll(): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams WHERE id = :id")
    suspend fun get(id: Long): ExamEntity?

    @Query(
        """
        SELECT e.*,
          (SELECT COUNT(*) FROM folders f WHERE f.examId = e.id) AS folderCount,
          (SELECT COUNT(*) FROM questions q JOIN documents d ON q.documentId = d.id JOIN folders f ON d.folderId = f.id
             WHERE f.examId = e.id AND q.status = 'ACCEPTED') AS questionCount,
          (SELECT MAX(a.at) FROM attempts a JOIN questions q ON a.questionId = q.id JOIN documents d ON q.documentId = d.id
             JOIN folders f ON d.folderId = f.id WHERE f.examId = e.id) AS lastStudied
        FROM exams e ORDER BY e.createdAt
        """,
    )
    fun observeSummaries(): Flow<List<ExamSummary>>
}

@Dao
interface FolderDao {
    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Query(
        """
        SELECT f.*,
          (SELECT COUNT(*) FROM documents d WHERE d.folderId = f.id) AS docCount,
          (SELECT COUNT(*) FROM questions q JOIN documents d ON q.documentId = d.id
             WHERE COALESCE(q.folderId, d.folderId) = f.id AND q.status = 'ACCEPTED') AS questionCount
        FROM folders f WHERE f.examId = :examId ORDER BY f.name COLLATE NOCASE
        """,
    )
    fun observeAll(examId: Long): Flow<List<FolderWithCounts>>

    @Query("SELECT * FROM folders WHERE id = :id")
    fun observe(id: Long): Flow<FolderEntity?>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun get(id: Long): FolderEntity?

    @Query("SELECT id FROM folders WHERE examId = :examId AND name = :name LIMIT 1")
    suspend fun idByName(examId: Long, name: String): Long?

    @Query("UPDATE folders SET locked = :locked WHERE id = :id")
    suspend fun setLocked(id: Long, locked: Boolean)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM folders WHERE examId = :examId ORDER BY name COLLATE NOCASE")
    fun observeForExam(examId: Long): Flow<List<FolderEntity>>
}

@Dao
interface DocumentDao {
    @Insert
    suspend fun insert(doc: DocumentEntity): Long

    @Query(
        """
        SELECT d.*,
          (SELECT COUNT(*) FROM questions q WHERE q.documentId = d.id AND q.status = 'ACCEPTED') AS accepted,
          (SELECT COUNT(*) FROM questions q WHERE q.documentId = d.id AND q.status = 'PENDING') AS pending
        FROM documents d WHERE d.folderId = :folderId ORDER BY d.importedAt DESC
        """,
    )
    fun observeForFolder(folderId: Long): Flow<List<DocumentWithCounts>>

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observe(id: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun get(id: Long): DocumentEntity?

    @Query("SELECT * FROM documents WHERE folderId = :folderId")
    suspend fun forFolder(folderId: Long): List<DocumentEntity>

    @Query("SELECT d.* FROM documents d JOIN folders f ON d.folderId = f.id WHERE f.examId = :examId")
    suspend fun forExam(examId: Long): List<DocumentEntity>

    /** A successful (or in-progress) import of the same file in the same folder. Failed imports don't count. */
    @Query("SELECT * FROM documents WHERE folderId = :folderId AND sha256 = :sha AND id != :exceptId AND status != 'FAILED' LIMIT 1")
    suspend fun findDuplicate(folderId: Long, sha: String, exceptId: Long): DocumentEntity?

    @Query("UPDATE documents SET sha256 = :sha WHERE id = :id")
    suspend fun setSha(id: Long, sha: String)

    @Query("UPDATE documents SET status = :status, pageCount = :pageCount, error = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, pageCount: Int, error: String?)

    /** The import queue: PDFs waiting to be copied/read or being read, oldest first. */
    @Query("SELECT * FROM documents WHERE status = 'IMPORTING' ORDER BY importedAt, id")
    suspend fun queued(): List<DocumentEntity>

    @Query("UPDATE documents SET attempts = attempts + 1 WHERE id = :id")
    suspend fun addAttempt(id: Long)

    /** Back into the queue (read again / try again). */
    @Query("UPDATE documents SET status = 'IMPORTING', attempts = 0, error = NULL WHERE id = :id")
    suspend fun requeue(id: Long)

    @Query("UPDATE documents SET locked = :locked WHERE id = :id")
    suspend fun setLocked(id: Long, locked: Boolean)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface QuestionDao {
    @Insert
    suspend fun insertAll(questions: List<QuestionEntity>)

    @Query("SELECT q.*, d.displayName AS docName, f.name AS folderName $POOL AND q.id != :excludeId ORDER BY RANDOM() LIMIT 1")
    suspend fun randomFromPool(examId: Long, excludeId: Long): PoolQuestion?

    @Query("SELECT COUNT(*) $POOL")
    fun poolCount(examId: Long): Flow<Int>

    @Query("SELECT f.id AS folderId, f.name AS folderName, COUNT(q.id) AS count $POOL GROUP BY f.id ORDER BY f.name COLLATE NOCASE")
    fun poolByFolder(examId: Long): Flow<List<FolderPoolCount>>

    @Query("SELECT q.id $POOL AND (:allFolders OR f.id IN (:folderIds)) ORDER BY RANDOM() LIMIT :limit")
    suspend fun randomPoolIds(examId: Long, allFolders: Boolean, folderIds: List<Long>, limit: Int): List<Long>

    @Query("SELECT q.*, d.displayName AS docName, f.name AS folderName $POOL AND q.id != :excludeId AND $MATCHES ORDER BY RANDOM() LIMIT 1")
    suspend fun randomFromPoolMatching(examId: Long, excludeId: Long, match: String): PoolQuestion?

    @Query("SELECT COUNT(*) $POOL AND $MATCHES")
    fun poolCountMatching(examId: Long, match: String): Flow<Int>

    @Query("SELECT COUNT(*) $POOL AND (:allFolders OR f.id IN (:folderIds))")
    suspend fun countIn(examId: Long, allFolders: Boolean, folderIds: List<Long>): Int

    @Query("SELECT COUNT(*) $POOL AND (:allFolders OR f.id IN (:folderIds)) AND $MATCHES")
    suspend fun countMatchingIn(examId: Long, allFolders: Boolean, folderIds: List<Long>, match: String): Int

    @Query("SELECT q.id $POOL AND (:allFolders OR f.id IN (:folderIds)) AND $MATCHES ORDER BY RANDOM() LIMIT :limit")
    suspend fun randomPoolIdsMatching(examId: Long, allFolders: Boolean, folderIds: List<Long>, match: String, limit: Int): List<Long>

    /** Topic search over the exam's imported questions, locked folders included (flagged in the result). */
    @Query(
        """
        SELECT q.*, d.displayName AS docName, f.name AS folderName, (f.locked OR d.locked) AS locked
        FROM questions q
        JOIN documents d ON q.documentId = d.id
        JOIN folders f ON f.id = COALESCE(q.folderId, d.folderId)
        WHERE f.examId = :examId AND q.status = 'ACCEPTED' AND d.status = 'READY' AND $MATCHES
        LIMIT 1000
        """,
    )
    suspend fun search(examId: Long, match: String): List<SearchHit>

    @Query("SELECT * FROM questions WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE documentId = :docId")
    suspend fun forDocument(docId: Long): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE documentId = :docId AND status = 'PENDING' ORDER BY number")
    fun pendingForDocument(docId: Long): Flow<List<QuestionEntity>>

    @Query("UPDATE questions SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: String)

    @Update
    suspend fun update(q: QuestionEntity)

    @Update
    suspend fun updateAll(qs: List<QuestionEntity>)

    @Query("DELETE FROM questions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT * FROM questions WHERE id = :id")
    suspend fun get(id: Long): QuestionEntity?

    /** A question with its PDF and the folder it is filed under. */
    @Query(
        """
        SELECT q.*, d.displayName AS docName, d.fileName AS docFileName, d.folderId AS docFolderId,
          f.id AS placeFolderId, f.name AS placeFolderName
        FROM questions q
        JOIN documents d ON q.documentId = d.id
        JOIN folders f ON f.id = COALESCE(q.folderId, d.folderId)
        WHERE q.id = :id
        """,
    )
    fun observeDetail(id: Long): Flow<QuestionDetail?>

    /** File a question under another subject folder (null = back to its PDF's folder) and topic. */
    @Query("UPDATE questions SET folderId = :folderId, topic = :topic WHERE id = :id")
    suspend fun refile(id: Long, folderId: Long?, topic: String?)

    /** Questions filed under a folder that is being deleted go back to their PDF's folder. */
    @Query("UPDATE questions SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: Long)

    /** Every topic tag used in the exam, for suggestions. */
    @Query(
        """
        SELECT DISTINCT q.topic FROM questions q JOIN documents d ON q.documentId = d.id
        JOIN folders f ON f.id = COALESCE(q.folderId, d.folderId)
        WHERE f.examId = :examId AND q.topic IS NOT NULL AND q.topic != '' ORDER BY q.topic COLLATE NOCASE
        """,
    )
    fun topics(examId: Long): Flow<List<String>>

    /** Accept every pending question in a PDF that has a usable answer. */
    @Query(
        """
        UPDATE questions SET status = 'ACCEPTED'
        WHERE documentId = :docId AND status = 'PENDING'
          AND answerIndex IS NOT NULL AND answerIndex < optionCount AND optionCount >= 2
        """,
    )
    suspend fun acceptValidPending(docId: Long): Int
}

@Dao
interface AttemptDao {
    @Insert
    suspend fun insert(attempt: AttemptEntity)

    @Insert
    suspend fun insertAll(attempts: List<AttemptEntity>)

    @Query("SELECT COUNT(*) AS total, COALESCE(SUM(a.correct), 0) AS correct $EXAM_ATTEMPTS AND a.chosenIndex IS NOT NULL")
    fun overall(examId: Long): Flow<Score>

    @Query(
        """
        SELECT COUNT(*) AS total, COALESCE(SUM(c), 0) AS correct FROM
          (SELECT a.correct AS c $EXAM_ATTEMPTS AND a.chosenIndex IS NOT NULL ORDER BY a.at DESC, a.id DESC LIMIT 50)
        """,
    )
    fun lastFifty(examId: Long): Flow<Score>

    @Query("SELECT COUNT(*) AS total, COALESCE(SUM(a.correct), 0) AS correct $EXAM_ATTEMPTS AND a.chosenIndex IS NOT NULL AND a.at >= :since")
    fun since(examId: Long, since: Long): Flow<Score>

    @Query("SELECT * FROM attempts WHERE sessionId = :sessionId")
    suspend fun forSession(sessionId: Long): List<AttemptEntity>

    /** Answered questions per local day ([offsetMs] = time-zone offset); day = days since 1970. */
    @Query(
        """
        SELECT (a.at + :offsetMs) / 86400000 AS day, COUNT(*) AS count $EXAM_ATTEMPTS
          AND a.chosenIndex IS NOT NULL AND a.at >= :since GROUP BY day
        """,
    )
    fun answeredPerDay(examId: Long, offsetMs: Long, since: Long): Flow<List<DayCount>>

    @Query(
        """
        SELECT f.name AS name, COUNT(a.id) AS total, COALESCE(SUM(a.correct), 0) AS correct $EXAM_ATTEMPTS
          AND a.chosenIndex IS NOT NULL GROUP BY f.id ORDER BY f.name COLLATE NOCASE
        """,
    )
    fun accuracyByFolder(examId: Long): Flow<List<FolderAccuracy>>

    @Query("SELECT COALESCE(SUM(a.timeMs), 0) $EXAM_ATTEMPTS")
    fun totalTimeMs(examId: Long): Flow<Long>
}

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: TestSessionEntity): Long

    @Query("SELECT * FROM test_sessions WHERE id = :id")
    suspend fun get(id: Long): TestSessionEntity?

    @Update
    suspend fun update(session: TestSessionEntity)

    @Query("DELETE FROM test_sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM test_sessions WHERE examId = :examId")
    suspend fun deleteForExam(examId: Long)

    @Query("SELECT * FROM test_sessions WHERE examId = :examId AND endedAt IS NULL ORDER BY startedAt DESC")
    fun observeInProgress(examId: Long): Flow<List<TestSessionEntity>>

    /** Finished tests with their totals, oldest first. */
    @Query(
        """
        SELECT s.id AS id, s.title AS title, s.startedAt AS startedAt, s.endedAt AS endedAt,
          s.elapsedMs AS elapsedMs, s.marksCorrect AS marksCorrect, s.marksWrong AS marksWrong,
          s.marksSkipped AS marksSkipped,
          COUNT(a.id) AS total,
          COALESCE(SUM(CASE WHEN a.correct = 1 THEN 1 ELSE 0 END), 0) AS correct,
          COALESCE(SUM(CASE WHEN a.chosenIndex IS NOT NULL AND a.correct = 0 THEN 1 ELSE 0 END), 0) AS wrong,
          COALESCE(SUM(CASE WHEN a.chosenIndex IS NULL THEN 1 ELSE 0 END), 0) AS skipped
        FROM test_sessions s LEFT JOIN attempts a ON a.sessionId = s.id
        WHERE s.examId = :examId AND s.endedAt IS NOT NULL
        GROUP BY s.id ORDER BY s.endedAt
        """,
    )
    fun observeFinished(examId: Long): Flow<List<TestSummary>>

    @Query(
        """
        SELECT (endedAt + :offsetMs) / 86400000 AS day, COUNT(*) AS count FROM test_sessions
        WHERE examId = :examId AND endedAt IS NOT NULL AND endedAt >= :since GROUP BY day
        """,
    )
    fun testsPerDay(examId: Long, offsetMs: Long, since: Long): Flow<List<DayCount>>
}
