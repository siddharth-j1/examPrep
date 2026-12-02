package com.examprep.app.ui.library

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.DocStatus
import com.examprep.app.data.DocumentEntity
import com.examprep.app.data.DocumentWithCounts
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.FolderWithCounts
import com.examprep.app.data.ImportProgress
import com.examprep.app.data.QStatus
import com.examprep.app.data.QuestionEntity
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.EmptyState
import com.examprep.app.ui.common.PdfSnippet
import com.examprep.app.ui.common.QuestionBlock
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.flagLabel
import com.examprep.app.ui.common.rememberSnackbarHost
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val LIST_PADDING = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)

// ======================= folders =======================

class LibraryViewModel(private val repo: ExamRepository) : ViewModel() {
    val folders: StateFlow<List<FolderWithCounts>?> =
        repo.folders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val exams = repo.exams
    val active = repo.activeExam
    val messages = repo.messages
    private val _copied = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 2)
    val copied = _copied

    fun copy(folderId: Long, toExamId: Long) = viewModelScope.launch { _copied.emit(repo.copyFolder(folderId, toExamId)) }

    fun create(name: String) = viewModelScope.launch { repo.createFolder(name) }
    fun setLocked(id: Long, locked: Boolean) = viewModelScope.launch { repo.setFolderLocked(id, locked) }
    fun delete(id: Long) = viewModelScope.launch { repo.deleteFolder(id) }
}

@Composable
fun LibraryScreen(onOpenFolder: (Long) -> Unit) {
    val vm = appViewModel { LibraryViewModel(it) }
    val folders by vm.folders.collectAsStateWithLifecycle()
    val exams by vm.exams.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    var copying by rememberSaveable { mutableStateOf<Long?>(null) }
    val snackbar = rememberSnackbarHost()
    LaunchedEffect(Unit) { vm.copied.collect { snackbar.showSnackbar(it) } }

    AppScaffold(
        title = "Library",
        showExam = true,
        snackbarHostState = snackbar,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("New folder") },
            )
        },
    ) { padding ->
        val list = folders
        when {
            list == null -> Unit
            list.isEmpty() -> EmptyState(
                "Make a folder for each subject",
                "For example Anatomy, Pharmacology, PSM. Import PDFs of MCQs into them.\n\n" +
                    "Lock a folder you haven't studied yet: you can still add PDFs to it, but its questions " +
                    "won't appear in practice or tests until you unlock it.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = LIST_PADDING,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it.folder.id }) { f ->
                    FolderRow(
                        f,
                        onOpen = { onOpenFolder(f.folder.id) },
                        onLock = { vm.setLocked(f.folder.id, it) },
                        onDelete = { deleting = f.folder.id },
                        onCopy = { copying = f.folder.id },
                    )
                }
            }
        }
    }

    if (creating) {
        NameDialog(onDismiss = { creating = false }, onCreate = { vm.create(it); creating = false })
    }
    copying?.let { folderId ->
        val others = exams.orEmpty().filter { it.id != active?.id }
        val folderName = folders?.firstOrNull { it.folder.id == folderId }?.folder?.name ?: ""
        AlertDialog(
            onDismissRequest = { copying = null },
            title = { Text("Copy \"$folderName\" to…") },
            text = {
                if (others.isEmpty()) {
                    Text("You have only one exam. Add another exam first (tap the exam name at the top, then Add exam).")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Its PDFs and questions are copied. Your answers and scores stay separate for each exam.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        others.forEach { e ->
                            TextButton(onClick = { vm.copy(folderId, e.id); copying = null }) { Text(e.name) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { copying = null }) { Text(if (others.isEmpty()) "OK" else "Cancel") } },
        )
    }
    deleting?.let { id ->
        val name = folders?.firstOrNull { it.folder.id == id }?.folder?.name ?: ""
        ConfirmDialog(
            title = "Delete \"$name\"?",
            body = "Its PDFs, questions and your answer history for them will be removed from this phone.",
            confirm = "Delete",
            onConfirm = { vm.delete(id); deleting = null },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun FolderRow(f: FolderWithCounts, onOpen: () -> Unit, onLock: (Boolean) -> Unit, onDelete: () -> Unit, onCopy: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f.folder.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${f.docCount} PDF${if (f.docCount == 1) "" else "s"} · ${f.questionCount} questions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LockLabel(f.folder.locked)
            }
            LockSwitch(f.folder.locked, onLock)
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${f.folder.name}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Copy to another exam") }, onClick = { menu = false; onCopy() })
                    DropdownMenuItem(text = { Text("Delete folder") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun LockLabel(locked: Boolean) {
    if (locked) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Lock, null, Modifier.padding(end = 4.dp).height(14.dp), tint = MaterialTheme.colorScheme.tertiary)
            Text("Locked · not used in practice", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}

/** Switch on = active (used in practice); off = locked. */
@Composable
private fun LockSwitch(locked: Boolean, onLock: (Boolean) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
        Switch(checked = !locked, onCheckedChange = { active -> onLock(!active) })
        Text(if (locked) "Locked" else "Active", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun NameDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New subject folder") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name, e.g. Anatomy") })
        },
        confirmButton = { TextButton(onClick = { onCreate(name) }, enabled = name.isNotBlank()) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ======================= one folder =======================

class FolderViewModel(private val repo: ExamRepository, private val folderId: Long) : ViewModel() {
    val folder = repo.folder(folderId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val documents: StateFlow<List<DocumentWithCounts>?> =
        repo.documents(folderId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val progress: StateFlow<Map<Long, ImportProgress>> = repo.importProgress
    val messages = repo.messages

    fun import(uris: List<Uri>) = repo.startImports(folderId, uris)
    fun reread(docId: Long) = repo.reread(docId)
    fun retry(doc: DocumentEntity) = repo.retry(doc)
    fun setFolderLocked(locked: Boolean) = viewModelScope.launch { repo.setFolderLocked(folderId, locked) }
    fun setDocLocked(id: Long, locked: Boolean) = viewModelScope.launch { repo.setDocumentLocked(id, locked) }
    fun delete(doc: DocumentEntity) = viewModelScope.launch { repo.deleteDocument(doc) }
}

@Composable
fun FolderScreen(folderId: Long, onBack: () -> Unit, onReview: (Long) -> Unit, onOpenPdf: (Long) -> Unit) {
    val vm = appViewModel { FolderViewModel(it, folderId) }
    val folder by vm.folder.collectAsStateWithLifecycle()
    val docs by vm.documents.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val snackbar = rememberSnackbarHost()
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    var rereading by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // Several PDFs at once: tap-and-hold in the picker to select more than one.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.import(uris)
    }
    // Android 13+: the reading progress notification needs permission (asked once; reading works either way).
    val context = LocalContext.current
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        picker.launch(arrayOf("application/pdf"))
    }
    fun pickPdfs() {
        val needsAsk = Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsAsk) { askedNotifications = true; notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        else picker.launch(arrayOf("application/pdf"))
    }

    AppScaffold(
        title = folder?.name ?: "",
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = { folder?.let { f -> LockSwitch(f.locked) { vm.setFolderLocked(it) } } },
        snackbarHostState = snackbar,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { pickPdfs() },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Import PDFs") },
            )
        },
    ) { padding ->
        val list = docs
        when {
            list == null -> Unit
            list.isEmpty() -> EmptyState(
                "No PDFs yet",
                "Tap Import PDFs and pick one or more PDFs of MCQs (tap and hold to select several). " +
                    "They're copied into the app and read on this phone. Nothing is uploaded.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = LIST_PADDING,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                folder?.takeIf { it.locked }?.let {
                    item { LockLabel(true) }
                }
                items(list, key = { it.doc.id }) { d ->
                    DocumentRow(
                        d,
                        progress[d.doc.id],
                        onLock = { vm.setDocLocked(d.doc.id, it) },
                        onDelete = { deleting = d.doc.id },
                        onReview = { onReview(d.doc.id) },
                        onOpen = { onOpenPdf(d.doc.id) },
                        onReread = { rereading = d.doc.id },
                        onRetry = { vm.retry(d.doc) },
                    )
                }
            }
        }
    }

    rereading?.let { id ->
        val doc = docs?.firstOrNull { it.doc.id == id }?.doc
        if (doc != null) {
            ConfirmDialog(
                title = "Read \"${doc.displayName}\" again?",
                body = "The PDF is read again with the newest version of the question reader (pictures, " +
                    "subjects and topics included). Your answer history, the subject/topic you set and the " +
                    "questions you corrected are kept.",
                confirm = "Read again",
                onConfirm = { vm.reread(doc.id); rereading = null },
                onDismiss = { rereading = null },
            )
        }
    }
    deleting?.let { id ->
        val doc = docs?.firstOrNull { it.doc.id == id }?.doc
        if (doc != null) {
            ConfirmDialog(
                title = "Delete \"${doc.displayName}\"?",
                body = "Its questions and your answer history for them will be removed.",
                confirm = "Delete",
                onConfirm = { vm.delete(doc); deleting = null },
                onDismiss = { deleting = null },
            )
        }
    }
}

@Composable
private fun DocumentRow(
    d: DocumentWithCounts,
    progress: ImportProgress?,
    onLock: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onReview: () -> Unit,
    onOpen: () -> Unit,
    onReread: () -> Unit,
    onRetry: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val busy = d.doc.status == DocStatus.IMPORTING
    val failed = d.doc.status == DocStatus.FAILED
    Card(onClick = onOpen, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.doc.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val status = when (d.doc.status) {
                        DocStatus.IMPORTING -> progress?.let { "Reading page ${it.page} of ${it.pages}…" } ?: "Waiting to be read…"
                        DocStatus.FAILED -> d.doc.error ?: "Import failed"
                        else -> "${d.doc.pageCount} pages · ${d.accepted} questions" +
                            if (d.pending > 0) " · ${d.pending} need review" else ""
                    }
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (d.doc.status == DocStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LockLabel(d.doc.locked)
                }
                if (busy && progress == null) {
                    // Still waiting in the queue: can be cancelled.
                    IconButton(onClick = onDelete) { Icon(Icons.Filled.Close, "Cancel importing ${d.doc.displayName}") }
                }
                if (!busy) {
                    if (!failed) LockSwitch(d.doc.locked, onLock)
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${d.doc.displayName}") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (failed) DropdownMenuItem(text = { Text("Try again") }, onClick = { menu = false; onRetry() })
                            DropdownMenuItem(text = { Text("Open PDF") }, onClick = { menu = false; onOpen() })
                            if (!failed) DropdownMenuItem(text = { Text("Read again (newest reader)") }, onClick = { menu = false; onReread() })
                            DropdownMenuItem(text = { Text("Delete PDF") }, onClick = { menu = false; onDelete() })
                        }
                    }
                }
            }
            if (d.doc.status == DocStatus.IMPORTING) {
                Spacer(Modifier.height(8.dp))
                val p = progress
                if (p != null && p.pages > 0) {
                    LinearProgressIndicator(progress = { p.page.toFloat() / p.pages }, modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 12.dp))
                }
            }
            if (failed) {
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            if (d.pending > 0) {
                TextButton(onClick = onReview) { Text("Review ${d.pending} flagged question${if (d.pending == 1) "" else "s"}") }
            }
        }
    }
}

// ======================= review flagged questions =======================

class ReviewViewModel(private val repo: ExamRepository, docId: Long) : ViewModel() {
    val doc = repo.document(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val pending: StateFlow<List<QuestionEntity>?> =
        repo.pendingQuestions(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val id = docId

    fun accept(q: QuestionEntity) = viewModelScope.launch { repo.setQuestionStatus(q.id, QStatus.ACCEPTED) }
    fun reject(q: QuestionEntity) = viewModelScope.launch { repo.setQuestionStatus(q.id, QStatus.REJECTED) }
    fun acceptAllValid() = viewModelScope.launch { repo.acceptValidPending(id) }
}

fun QuestionEntity.isUsable() = answerIndex != null && answerIndex in options.indices && options.size >= 2

@Composable
fun ReviewScreen(docId: Long, onBack: () -> Unit, onEdit: (Long) -> Unit, onOpenPdf: (Long, Int) -> Unit) {
    val vm = appViewModel { ReviewViewModel(it, docId) }
    val doc by vm.doc.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()

    AppScaffold(
        title = "Review · ${doc?.displayName ?: ""}",
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = {
            if (pending.orEmpty().any { it.isUsable() }) TextButton(onClick = { vm.acceptAllValid() }) { Text("Accept all") }
        },
    ) { padding ->
        val list = pending
        when {
            list == null -> Unit
            list.isEmpty() -> EmptyState("All reviewed", "Every question from this PDF is either in your practice pool or rejected.", Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = LIST_PADDING,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        "These questions were read from the PDF but something looked off. Accept the ones that look " +
                            "right, or tap Correct to fix the text, the options or the answer yourself.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(list, key = { it.id }) { q ->
                    ReviewCard(
                        q,
                        onAccept = { vm.accept(q) },
                        onReject = { vm.reject(q) },
                        onEdit = { onEdit(q.id) },
                        onOpenPdf = { onOpenPdf(q.documentId, q.page) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewCard(q: QuestionEntity, onAccept: () -> Unit, onReject: () -> Unit, onEdit: () -> Unit, onOpenPdf: () -> Unit) {
    Card(Modifier.fillMaxWidth().widthIn(max = 900.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            q.flags.forEach {
                Text("⚠ " + flagLabel(it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
            QuestionBlock(
                label = "Q${q.number} · page ${q.page}",
                stem = q.stem,
                options = q.options,
                chosen = null,
                answerIndex = q.answerIndex,
                reveal = q.answerIndex != null,
                onChoose = null,
                images = q.images,
                optionImages = q.optionImages,
            )
            q.answerText?.let {
                Text("The PDF's answer: “$it”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PdfSnippet(q)
            // Three equal buttons that fit a 360 dp phone: short labels, tight padding, one line.
            val pad = PaddingValues(horizontal = 6.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onReject, contentPadding = pad, modifier = Modifier.weight(1f)) { Text("Reject", maxLines = 1) }
                OutlinedButton(onClick = onEdit, contentPadding = pad, modifier = Modifier.weight(1f)) { Text("Correct", maxLines = 1) }
                Button(onClick = onAccept, enabled = q.isUsable(), contentPadding = pad, modifier = Modifier.weight(1f)) { Text("Accept", maxLines = 1) }
            }
        }
    }
}
