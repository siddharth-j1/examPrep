package com.examprep.app.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.room.withTransaction
import com.examprep.app.pdf.PdfLineExtractor
import com.examprep.app.pdf.PdfPages
import com.examprep.parser.Fuzzy
import com.examprep.parser.LineCleaner
import com.examprep.parser.McqParser
import com.examprep.parser.ParsedQuestion
import com.examprep.parser.TopicSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

data class ImportProgress(val page: Int, val pages: Int)

/**
 * All data access. Almost everything is scoped to the **active exam**: folders, practice pool,
 * search, tests and reports only ever see that exam's data. Switching exams switches the whole app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExamRepository(
    private val app: Application,
    private val db: AppDatabase,
    private val scope: CoroutineScope,
) {
    private val pdfDir = File(app.filesDir, "pdfs").apply { mkdirs() }
    private val imageDir = File(app.filesDir, "images").apply { mkdirs() }

    /** Reading a PDF is heavy; on a 4 GB phone they are read one at a time. */
    private val readLock = Mutex()

    fun pdfFile(doc: DocumentEntity): File = File(pdfDir, doc.fileName)
    fun pdfFile(fileName: String): File = File(pdfDir, fileName)

    /** A question picture's file ("12/img_3.jpg" → filesDir/images/12/img_3.jpg). */
    fun imageFile(path: String): File = File(imageDir, path)
    private fun docImageDir(docId: Long) = File(imageDir, docId.toString())
    private val prefs = app.getSharedPreferences("examprep", Context.MODE_PRIVATE)

    /** An import that was running when the app was killed will never finish: mark it failed. Imports wait for this. */
    private val startupCleanup = scope.launch {
        db.documents().failInterrupted("Import was interrupted. Delete this and import the PDF again.")
    }

    private val _importProgress = MutableStateFlow<Map<Long, ImportProgress>>(emptyMap())
    val importProgress: StateFlow<Map<Long, ImportProgress>> = _importProgress

    /** One-off messages for a snackbar ("Already imported", "No questions found"…). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    // ======================= exams =======================

    /** All exams, or null while loading. Empty = first launch (show setup). */
    val exams: StateFlow<List<ExamEntity>?> = db.exams().observeAll()
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun examSummaries(): Flow<List<ExamSummary>> = db.exams().observeSummaries()

    private val chosenExamId = MutableStateFlow(prefs.getLong(KEY_ACTIVE, -1L))

    /** The exam everything is about. Falls back to the first exam if the chosen one was deleted. */
    val activeExam: StateFlow<ExamEntity?> = combine(exams, chosenExamId) { list, id ->
        list?.firstOrNull { it.id == id } ?: list?.firstOrNull()
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val activeId: Flow<Long> = activeExam.filterNotNull().map { it.id }.distinctUntilChanged()

    /** Waits for the active exam (call only after setup has created one). */
    suspend fun examId(): Long = activeExam.filterNotNull().first().id
    private suspend fun exam(): ExamEntity = activeExam.filterNotNull().first()

    fun switchExam(id: Long) {
        chosenExamId.value = id
        prefs.edit().putLong(KEY_ACTIVE, id).apply()
        _practiceTopic.value = null
    }

    /** Creates an exam (with optional subject folders) and makes it active. */
    suspend fun createExam(exam: ExamEntity, subjects: List<String>): Long {
        val id = db.withTransaction {
            val id = db.exams().insert(exam.copy(id = 0, createdAt = System.currentTimeMillis()))
            subjects.forEach { db.folders().insert(FolderEntity(examId = id, name = it)) }
            id
        }
        switchExam(id)
        return id
    }

    suspend fun updateExam(exam: ExamEntity) = db.exams().update(exam)
    suspend fun getExam(id: Long): ExamEntity? = db.exams().get(id)

    /** Deletes an exam with its folders, PDFs, questions, answers and tests. */
    suspend fun deleteExam(id: Long) {
        val docs = db.documents().forExam(id)
        db.withTransaction {
            db.sessions().deleteForExam(id)
            db.exams().delete(id) // cascades: folders → documents → questions → attempts
        }
        docs.forEach { File(pdfDir, it.fileName).delete(); docImageDir(it.id).deleteRecursively() }
    }

    /**
     * Copies a folder (its PDFs and questions, not your answer history) into another exam, so the
     * same material can be practised there with separate stats.
     */
    suspend fun copyFolder(folderId: Long, toExamId: Long): String = withContext(Dispatchers.IO) {
        val src = db.folders().get(folderId) ?: return@withContext "Folder not found"
        val targetName = src.name.let { n -> if (db.folders().idByName(toExamId, n) == null) n else "$n (copy)" }
        db.withTransaction {
            val newFolder = db.folders().insert(FolderEntity(examId = toExamId, name = targetName, locked = src.locked))
            db.documents().forFolder(folderId).filter { it.status == DocStatus.READY }.forEach { doc ->
                val newFile = "${UUID.randomUUID()}.pdf"
                File(pdfDir, doc.fileName).takeIf { it.exists() }?.copyTo(File(pdfDir, newFile))
                val newDoc = db.documents().insert(doc.copy(id = 0, folderId = newFolder, fileName = newFile, importedAt = System.currentTimeMillis()))
                docImageDir(doc.id).takeIf { it.exists() }?.copyRecursively(docImageDir(newDoc), overwrite = true)
                fun moved(paths: List<String>) = paths.map { "$newDoc/" + it.substringAfter('/') }
                db.questions().insertAll(
                    db.questions().forDocument(doc.id).map {
                        // Filing under another folder only means something inside the original exam.
                        it.copy(id = 0, documentId = newDoc, folderId = null, images = moved(it.images), explanationImages = moved(it.explanationImages))
                    },
                )
            }
        }
        val examName = db.exams().get(toExamId)?.name ?: "the other exam"
        "Copied \"${src.name}\" to $examName"
    }

    // ======================= folders =======================
    fun folders(): Flow<List<FolderWithCounts>> = activeId.flatMapLatest { db.folders().observeAll(it) }
    fun folder(id: Long): Flow<FolderEntity?> = db.folders().observe(id)
    suspend fun createFolder(name: String): Long = db.folders().insert(FolderEntity(examId = examId(), name = name.trim()))
    suspend fun setFolderLocked(id: Long, locked: Boolean) = db.folders().setLocked(id, locked)

    suspend fun deleteFolder(id: Long) {
        val docs = db.documents().forFolder(id)
        db.withTransaction {
            db.questions().clearFolder(id) // questions filed here go back to their own PDF's folder
            db.folders().delete(id) // cascades to documents → questions → attempts
        }
        docs.forEach { File(pdfDir, it.fileName).delete(); docImageDir(it.id).deleteRecursively() }
    }

    fun examFolders(): Flow<List<FolderEntity>> = activeId.flatMapLatest { db.folders().observeForExam(it) }

    // ======================= documents =======================
    fun documents(folderId: Long): Flow<List<DocumentWithCounts>> = db.documents().observeForFolder(folderId)
    fun document(id: Long): Flow<DocumentEntity?> = db.documents().observe(id)
    suspend fun setDocumentLocked(id: Long, locked: Boolean) = db.documents().setLocked(id, locked)

    suspend fun deleteDocument(doc: DocumentEntity) {
        db.documents().delete(doc.id)
        File(pdfDir, doc.fileName).delete()
        docImageDir(doc.id).deleteRecursively()
    }

    /**
     * Imports PDFs in the background (survives leaving the screen). Every file is copied into app
     * storage straight away, so all of them show up at once; then they are read one at a time.
     */
    fun startImports(folderId: Long, uris: List<Uri>) {
        scope.launch {
            val copied = uris.mapNotNull { uri ->
                val name = withContext(Dispatchers.IO) { displayName(uri) } ?: "document.pdf"
                copyIn(folderId, name) { app.contentResolver.openInputStream(uri) ?: error("Can't open the selected file") }
            }
            copied.forEach { (docId, name) -> read(docId, name, reread = false) }
        }
    }

    /**
     * Debug builds only (see MainActivity): import a file the developer pushed into the app's own
     * external files folder, into the active exam's folder named [folderName] (created if missing).
     */
    fun debugImport(file: File, folderName: String) {
        scope.launch {
            // A fresh test install has no exam yet (setup is done on screen): use a default one.
            if (exams.filterNotNull().first().isEmpty()) createExam(ExamPreset.NEET_PG.toExam(), emptyList())
            val examId = examId()
            val folderId = db.folders().idByName(examId, folderName) ?: createFolder(folderName)
            importPdf(folderId, file.name) { file.inputStream() }
        }
    }

    /** Debug builds only (see MainActivity): re-read the active exam's PDFs named [displayName]. */
    fun debugReread(displayName: String) {
        scope.launch {
            startupCleanup.join()
            db.documents().forExam(examId()).filter { it.displayName == displayName && it.status == DocStatus.READY }.forEach { reread(it.id) }
        }
    }

    private suspend fun importPdf(folderId: Long, name: String, open: () -> InputStream) {
        copyIn(folderId, name, open)?.let { (docId, n) -> read(docId, n, reread = false) }
    }

    /** Copies a PDF into app storage as a new document waiting to be read; null if it's a duplicate or unreadable. */
    private suspend fun copyIn(folderId: Long, name: String, open: () -> InputStream): Pair<Long, String>? = withContext(Dispatchers.IO) {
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
                return@withContext null
            }
            db.documents().setSha(docId, sha)
            docId to name
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Copy failed for $name", e)
            fail(docId, 0, "Couldn't copy this PDF (${e.javaClass.simpleName}: ${e.message})")
            null
        }
    }

    /**
     * Reads the PDF again with the current parser. Questions are matched to the ones already there
     * (by number and text), so answer history is kept; questions you corrected stay as you left them.
     */
    fun reread(docId: Long) {
        scope.launch {
            val doc = db.documents().get(docId) ?: return@launch
            db.documents().setStatus(docId, DocStatus.IMPORTING, doc.pageCount, null)
            read(docId, doc.displayName, reread = true)
        }
    }

    /** Extracts, parses and stores one PDF's questions and pictures. */
    private suspend fun read(docId: Long, name: String, reread: Boolean) = readLock.withLock {
        withContext(Dispatchers.IO) {
            val doc = db.documents().get(docId) ?: return@withContext
            val file = pdfFile(doc)
            try {
                val started = System.currentTimeMillis()
                val extraction = PdfLineExtractor.extract(file) { page, pages ->
                    _importProgress.update { it + (docId to ImportProgress(page, pages)) }
                }
                val pages = extraction.pageCount
                if (extraction.lines.none { it.image == null }) {
                    fail(docId, pages, "No text found. This looks like a scanned PDF; scanned PDFs need OCR, which comes in a later version.", keepQuestions = reread)
                    return@withContext
                }
                val result = McqParser.parse(LineCleaner.clean(extraction.lines, pages))

                // Pictures: only the ones a question uses are saved.
                val used = result.questions.flatMap { it.images + it.explanationImages }.toSet()
                val dir = docImageDir(docId)
                dir.deleteRecursively()
                val crops = PdfPages.cropImages(file, extraction.images.filter { it.id in used }, dir)
                val fresh = result.questions.map { toEntity(docId, it, crops) }
                Log.i(
                    TAG,
                    "Read \"$name\": pages=$pages lines=${extraction.lines.size} pictures=${crops.size}/${extraction.images.size} " +
                        "style=${result.style} questions=${fresh.size} flagged=${fresh.count { it.flags.isNotEmpty() }} " +
                        "sections=${fresh.flatMap { it.sections.keys }.groupingBy { it }.eachCount()} in ${System.currentTimeMillis() - started} ms",
                )
                if (fresh.isEmpty()) {
                    fail(docId, pages, "No MCQs recognised. This PDF's question format isn't supported yet.", keepQuestions = reread)
                    return@withContext
                }
                val stats = db.withTransaction {
                    val stats = store(docId, fresh)
                    db.documents().setStatus(docId, DocStatus.READY, pages, null)
                    stats
                }
                val flagged = fresh.count { it.flags.isNotEmpty() }
                _messages.tryEmit(
                    "\"$name\": ${fresh.size} questions" + (if (flagged > 0) ", $flagged need review" else "") +
                        (if (reread && stats.kept > 0) " · ${stats.kept} you corrected were kept" else ""),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) { // includes Errors from PDF parsing; never crash the app over one PDF
                Log.e(TAG, "Reading failed for $name", e)
                fail(docId, 0, "Couldn't read this PDF (${e.javaClass.simpleName}: ${e.message})", keepQuestions = reread)
            } finally {
                _importProgress.update { it - docId }
            }
        }
    }

    private fun toEntity(docId: Long, q: ParsedQuestion, crops: Map<Int, File>): QuestionEntity {
        fun paths(ids: List<Int>) = ids.mapNotNull { id -> crops[id]?.let { "$docId/${it.name}" } }
        val images = paths(q.images)
        // A picture was found but couldn't be saved: the question still needs one.
        val flags = if (q.images.isNotEmpty() && images.isEmpty() && "mentions_image" !in q.flags) q.flags + "mentions_image" else q.flags
        return QuestionEntity(
            documentId = docId,
            number = q.number,
            page = q.page,
            stem = q.stem,
            options = q.options,
            answerIndex = q.answerIndex,
            sections = q.sections,
            flags = flags,
            status = if (flags.isEmpty()) QStatus.ACCEPTED else QStatus.PENDING,
            images = images,
            explanationImages = paths(q.explanationImages),
            meta = q.meta,
            answerText = q.answerText,
            topic = q.meta["topic"],
        )
    }

    private class StoreStats(val kept: Int)

    /**
     * Saves freshly parsed questions for a document, matching them to its existing questions so
     * attempts (answer history), filing and corrections survive a re-read.
     */
    private suspend fun store(docId: Long, fresh: List<QuestionEntity>): StoreStats {
        val old = db.questions().forDocument(docId).toMutableList()
        val updates = mutableListOf<QuestionEntity>()
        val inserts = mutableListOf<QuestionEntity>()
        var kept = 0
        for (f in fresh) {
            val match = old.filter { it.number == f.number }.maxByOrNull { Fuzzy.similarity(it.stem, f.stem) }
                ?.takeIf { it.stem.isBlank() || Fuzzy.similarity(it.stem, f.stem) >= 0.5 }
                ?: old.filter { Fuzzy.similarity(it.stem, f.stem) >= 0.85 }.maxByOrNull { Fuzzy.similarity(it.stem, f.stem) }
            if (match == null) { inserts += f; continue }
            old.remove(match)
            updates += when {
                match.edited -> { kept++; match.copy(page = f.page, images = f.images, explanationImages = f.explanationImages, meta = f.meta, answerText = f.answerText) }
                else -> {
                    val userTopic = match.topic != null && match.topic != match.meta["topic"]
                    val status = when {
                        match.status == QStatus.REJECTED -> QStatus.REJECTED
                        f.flags.isEmpty() -> QStatus.ACCEPTED
                        // You had already accepted it and the answer is the same.
                        match.status == QStatus.ACCEPTED && f.answerIndex != null && f.answerIndex == match.answerIndex && f.options.size == match.options.size -> QStatus.ACCEPTED
                        else -> QStatus.PENDING
                    }
                    f.copy(id = match.id, folderId = match.folderId, topic = if (userTopic) match.topic else f.topic, status = status)
                }
            }
        }
        // Old questions with no counterpart: drop them, except ones you corrected.
        val (keep, drop) = old.partition { it.edited }
        kept += keep.size
        if (drop.isNotEmpty()) db.questions().deleteByIds(drop.map { it.id })
        if (updates.isNotEmpty()) db.questions().updateAll(updates)
        if (inserts.isNotEmpty()) db.questions().insertAll(inserts)
        return StoreStats(kept)
    }

    /** Marks a document failed. A re-read that fails leaves the questions it already had in place. */
    private suspend fun fail(docId: Long, pages: Int, message: String, keepQuestions: Boolean = false) {
        if (keepQuestions && db.questions().forDocument(docId).isNotEmpty()) {
            val doc = db.documents().get(docId)
            db.documents().setStatus(docId, DocStatus.READY, doc?.pageCount ?: pages, null)
            _messages.tryEmit("Re-reading failed; the questions you had are unchanged. $message")
            return
        }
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

    // ======================= review, corrections, filing =======================
    fun pendingQuestions(docId: Long): Flow<List<QuestionEntity>> = db.questions().pendingForDocument(docId)
    suspend fun setQuestionStatus(id: Long, status: String) = db.questions().setStatus(id, status)
    suspend fun acceptValidPending(docId: Long): Int = db.questions().acceptValidPending(docId)

    fun questionDetail(id: Long): Flow<QuestionDetail?> = db.questions().observeDetail(id)

    /**
     * Saves your correction of a question. It goes into practice when it has a question, at least two
     * options and a valid answer; otherwise it stays in review. Re-reading the PDF won't undo it.
     */
    suspend fun saveCorrection(q: QuestionEntity): Boolean {
        val options = q.options.map { it.trim() }
        val usable = q.stem.isNotBlank() && options.size >= 2 && options.none { it.isEmpty() } && q.answerIndex != null && q.answerIndex in options.indices
        db.questions().update(
            q.copy(
                stem = q.stem.trim(),
                options = options,
                optionCount = options.size,
                flags = if (usable) emptyList() else q.flags,
                status = if (usable) QStatus.ACCEPTED else QStatus.PENDING,
                edited = true,
            ),
        )
        return usable
    }

    /** Files a question under [folderId] (its PDF's own folder = no override) with [topic]. */
    suspend fun refile(questionId: Long, folderId: Long, topic: String?) {
        val q = db.questions().get(questionId) ?: return
        val docFolder = db.documents().get(q.documentId)?.folderId
        db.questions().refile(questionId, folderId.takeIf { it != docFolder }, topic?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Creates a subject folder in the active exam (or finds one with that name) and returns its id. */
    suspend fun folderNamed(name: String): Long =
        db.folders().idByName(examId(), name.trim()) ?: createFolder(name)

    /** Takes a question out of practice and into its PDF's review list. */
    suspend fun flagForReview(questionId: Long, reason: String = "user_flagged") {
        val q = db.questions().get(questionId) ?: return
        db.questions().update(q.copy(flags = (q.flags + reason).distinct(), status = QStatus.PENDING))
    }

    /** Topic tags used in the active exam. */
    fun topics(): Flow<List<String>> = activeId.flatMapLatest { db.questions().topics(it) }

    // ======================= topic search =======================
    /** What the Practice screen is focused on ("bones"), or null for all active questions. */
    private val _practiceTopic = MutableStateFlow<String?>(null)
    val practiceTopic: StateFlow<String?> = _practiceTopic
    fun setPracticeTopic(topic: String?) { _practiceTopic.value = topic?.takeIf { it.isNotBlank() } }

    data class SearchResult(val query: TopicSearch.Query, val hits: List<SearchHit>)

    /** A topic as an FTS expression, with the exam's related-terms setting (quoted topics are always exact). */
    private suspend fun matchFor(topic: String?): String? =
        topic?.let { TopicSearch.build(it, related = exam().relatedTerms).match }

    /** Questions about [text] in the active exam, best matches first. Locked folders are included but flagged. */
    suspend fun search(text: String, related: Boolean): SearchResult = withContext(Dispatchers.IO) {
        val q = TopicSearch.build(text, related)
        val match = q.match ?: return@withContext SearchResult(q, emptyList())
        val hits = safeMatch(emptyList()) { db.questions().search(examId(), match) }
        // Questions tagged with the topic (or filed under a folder of that name) come first.
        SearchResult(q, hits.sortedByDescending { h ->
            TopicSearch.score(q.prefixes, h.question.stem, h.question.options, h.question.sections.values) +
                3 * TopicSearch.score(q.prefixes, (h.question.topic ?: "") + " " + h.folderName, emptyList(), emptyList())
        })
    }

    /** A malformed MATCH expression raises an SQLite error; treat it as "no results". */
    private inline fun <T> safeMatch(fallback: T, block: () -> T): T =
        try { block() } catch (e: SQLiteException) { Log.w(TAG, "FTS query failed", e); fallback }

    // ======================= quick practice =======================
    /** Practice pool size in the active exam, optionally restricted to a topic. */
    fun poolCount(topic: String?): Flow<Int> = activeExam.filterNotNull().flatMapLatest { e ->
        val match = topic?.let { TopicSearch.build(it, related = e.relatedTerms).match }
        if (match == null) db.questions().poolCount(e.id)
        else db.questions().poolCountMatching(e.id, match).catch { emit(0) }
    }

    suspend fun nextQuickQuestion(excludeId: Long, topic: String? = null): PoolQuestion? {
        val examId = examId()
        val match = matchFor(topic)
        if (match == null) return db.questions().randomFromPool(examId, excludeId) ?: db.questions().randomFromPool(examId, -1)
        return safeMatch(null) {
            db.questions().randomFromPoolMatching(examId, excludeId, match) ?: db.questions().randomFromPoolMatching(examId, -1, match)
        }
    }

    suspend fun recordAttempt(attempt: AttemptEntity) = db.attempts().insert(attempt)

    fun overallScore(): Flow<Score> = activeId.flatMapLatest { db.attempts().overall(it) }
    fun lastFiftyScore(): Flow<Score> = activeId.flatMapLatest { db.attempts().lastFifty(it) }
    fun todayScore(): Flow<Score> = activeId.flatMapLatest { db.attempts().since(it, startOfToday()) }

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // ======================= tests =======================
    fun poolByFolder(): Flow<List<FolderPoolCount>> = activeId.flatMapLatest { db.questions().poolByFolder(it) }

    /** How many active questions a test could draw from (all unlocked folders or [folderIds], optional topic). */
    suspend fun countAvailable(folderIds: List<Long>?, topic: String?): Int {
        val examId = examId()
        val match = matchFor(topic)
        return if (match == null) db.questions().countIn(examId, folderIds == null, folderIds.orEmpty())
        else safeMatch(0) { db.questions().countMatchingIn(examId, folderIds == null, folderIds.orEmpty(), match) }
    }

    /**
     * Picks random questions from the active exam (all unlocked folders or [folderIds], optional topic).
     * [timeLimitSec] is for the whole test (null = untimed). Returns the test id, or null if no questions.
     */
    suspend fun createTest(
        count: Int,
        folderIds: List<Long>?,
        topic: String?,
        title: String,
        timeLimitSec: Int?,
        marksCorrect: Double,
        marksWrong: Double,
        marksSkipped: Double = 0.0,
    ): Long? {
        val examId = examId()
        val match = matchFor(topic)
        val ids = if (match == null) db.questions().randomPoolIds(examId, folderIds == null, folderIds.orEmpty(), count)
        else safeMatch(emptyList()) { db.questions().randomPoolIdsMatching(examId, folderIds == null, folderIds.orEmpty(), match, count) }
        if (ids.isEmpty()) return null
        return db.sessions().insert(
            TestSessionEntity(
                examId = examId,
                startedAt = System.currentTimeMillis(),
                questionIds = ids,
                timeLimitSec = timeLimitSec,
                marksCorrect = marksCorrect,
                marksWrong = marksWrong,
                marksSkipped = marksSkipped,
                title = title,
                answers = List(ids.size) { -1 },
                timeSpentMs = List(ids.size) { 0L },
            ),
        )
    }

    suspend fun session(id: Long): TestSessionEntity? = db.sessions().get(id)

    fun inProgressTests(): Flow<List<TestSessionEntity>> = activeId.flatMapLatest { db.sessions().observeInProgress(it) }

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

    // ======================= report card =======================
    fun finishedTests(): Flow<List<TestSummary>> = activeId.flatMapLatest { db.sessions().observeFinished(it) }
    fun accuracyByFolder(): Flow<List<FolderAccuracy>> = activeId.flatMapLatest { db.attempts().accuracyByFolder(it) }
    fun totalTimeMs(): Flow<Long> = activeId.flatMapLatest { db.attempts().totalTimeMs(it) }

    /** Local time-zone offset, so "day" boundaries are midnight here, not in UTC. */
    fun zoneOffsetMs(): Long = TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()

    fun answeredPerDay(since: Long): Flow<List<DayCount>> =
        activeId.flatMapLatest { db.attempts().answeredPerDay(it, zoneOffsetMs(), since) }
    fun testsPerDay(since: Long): Flow<List<DayCount>> =
        activeId.flatMapLatest { db.sessions().testsPerDay(it, zoneOffsetMs(), since) }

    private companion object {
        const val TAG = "ExamPrepImport"
        const val KEY_ACTIVE = "activeExamId"
    }
}
