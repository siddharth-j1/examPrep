package com.examprep.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Questions that may be served: accepted, valid answer, imported, and not locked at folder or PDF level. */
private const val POOL = """
    FROM questions q
    JOIN documents d ON q.documentId = d.id
    JOIN folders f ON d.folderId = f.id
    WHERE q.status = 'ACCEPTED'
      AND q.answerIndex IS NOT NULL AND q.answerIndex < q.optionCount
      AND d.status = 'READY' AND d.locked = 0 AND f.locked = 0
"""

/** Restricts to questions whose text matches an FTS4 expression built by TopicSearch. */
private const val MATCHES = "q.id IN (SELECT rowid FROM questions_fts WHERE questions_fts MATCH :match)"

@Dao
interface FolderDao {
    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Query(
        """
        SELECT f.*,
          (SELECT COUNT(*) FROM documents d WHERE d.folderId = f.id) AS docCount,
          (SELECT COUNT(*) FROM questions q JOIN documents d ON q.documentId = d.id
             WHERE d.folderId = f.id AND q.status = 'ACCEPTED') AS questionCount
        FROM folders f ORDER BY f.name COLLATE NOCASE
        """,
    )
    fun observeAll(): Flow<List<FolderWithCounts>>

    @Query("SELECT * FROM folders WHERE id = :id")
    fun observe(id: Long): Flow<FolderEntity?>

    @Query("SELECT id FROM folders WHERE name = :name LIMIT 1")
    suspend fun idByName(name: String): Long?

    @Query("UPDATE folders SET locked = :locked WHERE id = :id")
    suspend fun setLocked(id: Long, locked: Boolean)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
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

    @Query("SELECT * FROM documents WHERE folderId = :folderId")
    suspend fun forFolder(folderId: Long): List<DocumentEntity>

    /** A successful (or in-progress) import of the same file in the same folder. Failed imports don't count. */
    @Query("SELECT * FROM documents WHERE folderId = :folderId AND sha256 = :sha AND id != :exceptId AND status != 'FAILED' LIMIT 1")
    suspend fun findDuplicate(folderId: Long, sha: String, exceptId: Long): DocumentEntity?

    @Query("UPDATE documents SET sha256 = :sha WHERE id = :id")
    suspend fun setSha(id: Long, sha: String)

    @Query("UPDATE documents SET status = :status, pageCount = :pageCount, error = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, pageCount: Int, error: String?)

    @Query("UPDATE documents SET status = 'FAILED', error = :error WHERE status = 'IMPORTING'")
    suspend fun failInterrupted(error: String)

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
    suspend fun randomFromPool(excludeId: Long): PoolQuestion?

    @Query("SELECT COUNT(*) $POOL")
    fun poolCount(): Flow<Int>

    @Query("SELECT f.id AS folderId, f.name AS folderName, COUNT(q.id) AS count $POOL GROUP BY f.id ORDER BY f.name COLLATE NOCASE")
    fun poolByFolder(): Flow<List<FolderPoolCount>>

    @Query("SELECT q.id $POOL AND (:allFolders OR f.id IN (:folderIds)) ORDER BY RANDOM() LIMIT :limit")
    suspend fun randomPoolIds(allFolders: Boolean, folderIds: List<Long>, limit: Int): List<Long>

    @Query("SELECT q.*, d.displayName AS docName, f.name AS folderName $POOL AND q.id != :excludeId AND $MATCHES ORDER BY RANDOM() LIMIT 1")
    suspend fun randomFromPoolMatching(excludeId: Long, match: String): PoolQuestion?

    @Query("SELECT COUNT(*) $POOL AND $MATCHES")
    fun poolCountMatching(match: String): Flow<Int>

    @Query("SELECT COUNT(*) $POOL AND (:allFolders OR f.id IN (:folderIds))")
    suspend fun countIn(allFolders: Boolean, folderIds: List<Long>): Int

    @Query("SELECT COUNT(*) $POOL AND (:allFolders OR f.id IN (:folderIds)) AND $MATCHES")
    suspend fun countMatchingIn(allFolders: Boolean, folderIds: List<Long>, match: String): Int

    @Query("SELECT q.id $POOL AND (:allFolders OR f.id IN (:folderIds)) AND $MATCHES ORDER BY RANDOM() LIMIT :limit")
    suspend fun randomPoolIdsMatching(allFolders: Boolean, folderIds: List<Long>, match: String, limit: Int): List<Long>

    /** Topic search over every imported question, locked folders included (flagged in the result). */
    @Query(
        """
        SELECT q.*, d.displayName AS docName, f.name AS folderName, (f.locked OR d.locked) AS locked
        FROM questions q
        JOIN documents d ON q.documentId = d.id
        JOIN folders f ON d.folderId = f.id
        WHERE q.status = 'ACCEPTED' AND d.status = 'READY' AND $MATCHES
        LIMIT 1000
        """,
    )
    suspend fun search(match: String): List<SearchHit>

    @Query("SELECT * FROM questions WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE documentId = :docId AND status = 'PENDING' ORDER BY number")
    fun pendingForDocument(docId: Long): Flow<List<QuestionEntity>>

    @Query("UPDATE questions SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: String)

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

    @Query("SELECT COUNT(*) AS total, COALESCE(SUM(correct), 0) AS correct FROM attempts WHERE chosenIndex IS NOT NULL")
    fun overall(): Flow<Score>

    @Query(
        """
        SELECT COUNT(*) AS total, COALESCE(SUM(correct), 0) AS correct FROM
          (SELECT correct FROM attempts WHERE chosenIndex IS NOT NULL ORDER BY at DESC, id DESC LIMIT 50)
        """,
    )
    fun lastFifty(): Flow<Score>

    @Query("SELECT COUNT(*) AS total, COALESCE(SUM(correct), 0) AS correct FROM attempts WHERE chosenIndex IS NOT NULL AND at >= :since")
    fun since(since: Long): Flow<Score>

    @Query("SELECT * FROM attempts WHERE sessionId = :sessionId")
    suspend fun forSession(sessionId: Long): List<AttemptEntity>

    /** Answered questions per local day ([offsetMs] = time-zone offset); day = days since 1970. */
    @Query(
        """
        SELECT (at + :offsetMs) / 86400000 AS day, COUNT(*) AS count FROM attempts
        WHERE chosenIndex IS NOT NULL AND at >= :since GROUP BY day
        """,
    )
    fun answeredPerDay(offsetMs: Long, since: Long): Flow<List<DayCount>>

    @Query(
        """
        SELECT f.name AS name, COUNT(a.id) AS total, COALESCE(SUM(a.correct), 0) AS correct
        FROM attempts a
        JOIN questions q ON a.questionId = q.id
        JOIN documents d ON q.documentId = d.id
        JOIN folders f ON d.folderId = f.id
        WHERE a.chosenIndex IS NOT NULL
        GROUP BY f.id ORDER BY f.name COLLATE NOCASE
        """,
    )
    fun accuracyByFolder(): Flow<List<FolderAccuracy>>

    @Query("SELECT COALESCE(SUM(timeMs), 0) FROM attempts")
    fun totalTimeMs(): Flow<Long>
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

    @Query("SELECT * FROM test_sessions WHERE endedAt IS NULL ORDER BY startedAt DESC")
    fun observeInProgress(): Flow<List<TestSessionEntity>>

    /** Finished tests with their totals, oldest first. */
    @Query(
        """
        SELECT s.id AS id, s.title AS title, s.startedAt AS startedAt, s.endedAt AS endedAt,
          s.elapsedMs AS elapsedMs, s.marksCorrect AS marksCorrect, s.marksWrong AS marksWrong,
          COUNT(a.id) AS total,
          COALESCE(SUM(CASE WHEN a.correct = 1 THEN 1 ELSE 0 END), 0) AS correct,
          COALESCE(SUM(CASE WHEN a.chosenIndex IS NOT NULL AND a.correct = 0 THEN 1 ELSE 0 END), 0) AS wrong,
          COALESCE(SUM(CASE WHEN a.chosenIndex IS NULL THEN 1 ELSE 0 END), 0) AS skipped
        FROM test_sessions s LEFT JOIN attempts a ON a.sessionId = s.id
        WHERE s.endedAt IS NOT NULL
        GROUP BY s.id ORDER BY s.endedAt
        """,
    )
    fun observeFinished(): Flow<List<TestSummary>>

    @Query(
        """
        SELECT (endedAt + :offsetMs) / 86400000 AS day, COUNT(*) AS count FROM test_sessions
        WHERE endedAt IS NOT NULL AND endedAt >= :since GROUP BY day
        """,
    )
    fun testsPerDay(offsetMs: Long, since: Long): Flow<List<DayCount>>
}
