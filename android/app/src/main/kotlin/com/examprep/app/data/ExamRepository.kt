package com.examprep.app.data

import android.app.Application
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.room.withTransaction
import com.examprep.app.pdf.PdfLineExtractor
import com.examprep.parser.LineCleaner
import com.examprep.parser.McqParser
import com.examprep.parser.TopicSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

data class ImportProgress(val page: Int, val pages: Int)

class ExamRepository(
    private val app: Application,
    private val db: AppDatabase,
    private val scope: CoroutineScope,
) {
    private val pdfDir = File(app.filesDir, "pdfs").apply { mkdirs() }

    /** An import that was running when the app was killed will never finish: mark it failed. Imports wait for this. */
    private val startupCleanup = scope.launch {
        db.documents().failInterrupted("Import was interrupted. Delete this and import the PDF again.")
    }

    private val _importProgress = MutableStateFlow<Map<Long, ImportProgress>>(emptyMap())
    val importProgress: StateFlow<Map<Long, ImportProgress>> = _importProgress

    /** One-off messages for a snackbar ("Already imported", "No questions found"…). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    // ---------- folders ----------
    fun folders(): Flow<List<FolderWithCounts>> = db.folders().observeAll()
    fun folder(id: Long): Flow<FolderEntity?> = db.folders().observe(id)
    suspend fun createFolder(name: String): Long = db.folders().insert(FolderEntity(name = name.trim()))
    suspend fun setFolderLocked(id: Long, locked: Boolean) = db.folders().setLocked(id, locked)

    suspend fun deleteFolder(id: Long) {
        val docs = db.documents().forFolder(id)
        db.folders().delete(id) // cascades to documents → questions → attempts
        docs.forEach { File(pdfDir, it.fileName).delete() }
    }

    // ---------- documents ----------
    fun documents(folderId: Long): Flow<List<DocumentWithCounts>> = db.documents().observeForFolder(folderId)
    fun document(id: Long): Flow<DocumentEntity?> = db.documents().observe(id)
    suspend fun setDocumentLocked(id: Long, locked: Boolean) = db.documents().setLocked(id, locked)

    suspend fun deleteDocument(doc: DocumentEntity) {
        db.documents().delete(doc.id)
        File(pdfDir, doc.fileName).delete()
    }

    /** Copies the PDF into app storage and parses it in the background (survives leaving the screen). */
    fun startImport(folderId: Long, uri: Uri) {
        scope.launch {
            val name = withContext(Dispatchers.IO) { displayName(uri) } ?: "document.pdf"
            importPdf(folderId, name) {
                app.contentResolver.openInputStream(uri) ?: error("Can't open the selected file")
            }
        }
    }

    /**
     * Debug builds only (see MainActivity): import a file the developer pushed into the app's own
     * external files folder, into the folder named [folderName] (created if missing).
     */
    fun debugImport(file: File, folderName: String) {
        scope.launch {
            val folderId = db.folders().idByName(folderName) ?: createFolder(folderName)
            importPdf(folderId, file.name) { file.inputStream() }
        }
    }

    private suspend fun importPdf(folderId: Long, name: String, open: () -> InputStream) = withContext(Dispatchers.IO) {
        startupCleanup.join()
        val fileName = "${UUID.randomUUID()}.pdf"
        val file = File(pdfDir, fileName)
        val docId = db.documents().insert(DocumentEntity(folderId = folderId, displayName = name, fileName = fileName))
        try {
            val sha = copyWithSha256(open, file)
            if (db.documents().findDuplicate(folderId, sha, exceptId = docId) != null) {
                db.documents().delete(docId)
                file.delete()
                _messages.tryEmit("\"$name\" is already in this folder")
                return@withContext
            }
            db.documents().setSha(docId, sha)

            val started = System.currentTimeMillis()
            val extraction = PdfLineExtractor.extract(file) { page, pages ->
                _importProgress.update { it + (docId to ImportProgress(page, pages)) }
            }
            val pages = extraction.pageCount
            if (extraction.lines.isEmpty()) {
                fail(docId, pages, "No text found. This looks like a scanned PDF; scanned PDFs need OCR, which comes in a later version.")
                return@withContext
            }
            val result = McqParser.parse(LineCleaner.clean(extraction.lines, pages))
            val questions = result.questions.map { q ->
                QuestionEntity(
                    documentId = docId,
                    number = q.number,
                    page = q.page,
                    stem = q.stem,
                    options = q.options,
                    answerIndex = q.answerIndex,
                    sections = q.sections,
                    flags = q.flags,
                    status = if (q.flags.isEmpty()) QStatus.ACCEPTED else QStatus.PENDING,
                )
            }
            Log.i(
                TAG,
                "Imported \"$name\": pages=$pages lines=${extraction.lines.size} style=${result.style} " +
                    "questions=${questions.size} flagged=${questions.count { it.flags.isNotEmpty() }} " +
                    "sections=${questions.flatMap { it.sections.keys }.groupingBy { it }.eachCount()} " +
                    "in ${System.currentTimeMillis() - started} ms",
            )
            if (questions.isEmpty()) {
                fail(docId, pages, "No MCQs recognised. This PDF's question format isn't supported yet.")
                return@withContext
            }
            db.withTransaction {
                db.questions().insertAll(questions)
                db.documents().setStatus(docId, DocStatus.READY, pages, null)
            }
            val flagged = questions.count { it.flags.isNotEmpty() }
            _messages.tryEmit(
                "\"$name\": ${questions.size} questions" + if (flagged > 0) ", $flagged need review" else "",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // includes Errors from PDF parsing; never crash the app over one PDF
            Log.e(TAG, "Import failed for $name", e)
            fail(docId, 0, "Couldn't read this PDF (${e.javaClass.simpleName}: ${e.message})")
        } finally {
            _importProgress.update { it - docId }
        }
    }

    private suspend fun fail(docId: Long, pages: Int, message: String) {
        db.documents().setStatus(docId, DocStatus.FAILED, pages, message)
        _messages.tryEmit(message)
    }

    private fun displayName(uri: Uri): String? =
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun copyWithSha256(open: () -> InputStream, dest: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(open(), digest).use { src -> dest.outputStream().use { src.copyTo(it) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------- review ----------
    fun pendingQuestions(docId: Long): Flow<List<QuestionEntity>> = db.questions().pendingForDocument(docId)
    suspend fun setQuestionStatus(id: Long, status: String) = db.questions().setStatus(id, status)
    suspend fun acceptValidPending(docId: Long): Int = db.questions().acceptValidPending(docId)

    // ---------- topic search ----------
    /** What the Practice screen is focused on ("bones"), or null for all active questions. */
    private val _practiceTopic = MutableStateFlow<String?>(null)
    val practiceTopic: StateFlow<String?> = _practiceTopic
    fun setPracticeTopic(topic: String?) { _practiceTopic.value = topic?.takeIf { it.isNotBlank() } }

    data class SearchResult(val query: TopicSearch.Query, val hits: List<SearchHit>)

    /** Questions about [text], best matches first. Locked folders are included but flagged. */
    suspend fun search(text: String, related: Boolean): SearchResult = withContext(Dispatchers.IO) {
        val q = TopicSearch.build(text, related)
        val match = q.match ?: return@withContext SearchResult(q, emptyList())
        val hits = safeMatch(emptyList()) { db.questions().search(match) }
        SearchResult(q, hits.sortedByDescending { h ->
            TopicSearch.score(q.prefixes, h.question.stem, h.question.options, h.question.sections.values)
        })
    }

    /** A malformed MATCH expression raises an SQLite error; treat it as "no results". */
    private inline fun <T> safeMatch(fallback: T, block: () -> T): T =
        try { block() } catch (e: SQLiteException) { Log.w(TAG, "FTS query failed", e); fallback }

    // ---------- quick practice ----------
    fun poolCount(): Flow<Int> = db.questions().poolCount()

    /** Practice pool size, optionally restricted to a topic. */
    fun poolCount(topic: String?): Flow<Int> {
        val match = topic?.let { TopicSearch.build(it).match } ?: return db.questions().poolCount()
        return db.questions().poolCountMatching(match).catch { emit(0) }
    }

    suspend fun nextQuickQuestion(excludeId: Long, topic: String? = null): PoolQuestion? {
        val match = topic?.let { TopicSearch.build(it).match }
        if (match == null) return db.questions().randomFromPool(excludeId) ?: db.questions().randomFromPool(-1)
        return safeMatch(null) {
            db.questions().randomFromPoolMatching(excludeId, match) ?: db.questions().randomFromPoolMatching(-1, match)
        }
    }

    suspend fun recordAttempt(attempt: AttemptEntity) = db.attempts().insert(attempt)

    fun overallScore(): Flow<Score> = db.attempts().overall()
    fun lastFiftyScore(): Flow<Score> = db.attempts().lastFifty()
    fun todayScore(): Flow<Score> = db.attempts().since(startOfToday())

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // ---------- tests ----------
    fun poolByFolder(): Flow<List<FolderPoolCount>> = db.questions().poolByFolder()

    /** How many active questions a test could draw from (all unlocked folders or [folderIds], optional topic). */
    suspend fun countAvailable(folderIds: List<Long>?, topic: String?): Int {
        val match = topic?.let { TopicSearch.build(it).match }
        return if (match == null) db.questions().countIn(folderIds == null, folderIds.orEmpty())
        else safeMatch(0) { db.questions().countMatchingIn(folderIds == null, folderIds.orEmpty(), match) }
    }

    /** Picks random questions from the pool (all unlocked folders or [folderIds], optional topic). Null if none. */
    suspend fun createTest(
        count: Int,
        folderIds: List<Long>?,
        topic: String?,
        title: String,
        secondsPerQuestion: Int?,
        marksCorrect: Int,
        marksWrong: Int,
    ): Long? {
        val match = topic?.let { TopicSearch.build(it).match }
        val ids = if (match == null) db.questions().randomPoolIds(folderIds == null, folderIds.orEmpty(), count)
        else safeMatch(emptyList()) { db.questions().randomPoolIdsMatching(folderIds == null, folderIds.orEmpty(), match, count) }
        if (ids.isEmpty()) return null
        return db.sessions().insert(
            TestSessionEntity(
                startedAt = System.currentTimeMillis(),
                questionIds = ids,
                timeLimitSec = secondsPerQuestion?.let { it * ids.size },
                marksCorrect = marksCorrect,
                marksWrong = marksWrong,
                title = title,
                answers = List(ids.size) { -1 },
                timeSpentMs = List(ids.size) { 0L },
            ),
        )
    }

    suspend fun session(id: Long): TestSessionEntity? = db.sessions().get(id)

    fun inProgressTests(): Flow<List<TestSessionEntity>> = db.sessions().observeInProgress()

    /** Saves an in-progress test. Runs on the app scope so it completes even as the screen closes. */
    fun saveProgress(session: TestSessionEntity) {
        scope.launch(Dispatchers.IO) { db.sessions().update(session) }
    }

    suspend fun discardTest(id: Long) = db.sessions().delete(id)

    suspend fun questionsInOrder(ids: List<Long>): List<QuestionEntity> {
        val byId = ids.chunked(500).flatMap { db.questions().getByIds(it) }.associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    /** Records every answer and closes the test ([final] carries the last saved state). */
    suspend fun submitTest(final: TestSessionEntity, attempts: List<AttemptEntity>) = db.withTransaction {
        db.attempts().insertAll(attempts)
        db.sessions().update(final.copy(endedAt = System.currentTimeMillis()))
    }

    suspend fun attemptsForSession(sessionId: Long): List<AttemptEntity> = db.attempts().forSession(sessionId)

    // ---------- report card ----------
    fun finishedTests(): Flow<List<TestSummary>> = db.sessions().observeFinished()
    fun accuracyByFolder(): Flow<List<FolderAccuracy>> = db.attempts().accuracyByFolder()
    fun totalTimeMs(): Flow<Long> = db.attempts().totalTimeMs()

    /** Local time-zone offset, so "day" boundaries are midnight here, not in UTC. */
    fun zoneOffsetMs(): Long = TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()

    fun answeredPerDay(since: Long): Flow<List<DayCount>> = db.attempts().answeredPerDay(zoneOffsetMs(), since)
    fun testsPerDay(since: Long): Flow<List<DayCount>> = db.sessions().testsPerDay(zoneOffsetMs(), since)

    private companion object {
        const val TAG = "ExamPrepImport"
    }
}
