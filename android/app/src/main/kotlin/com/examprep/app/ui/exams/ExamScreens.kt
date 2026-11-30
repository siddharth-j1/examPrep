package com.examprep.app.ui.exams

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamEntity
import com.examprep.app.data.ExamPreset
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.ExamSummary
import com.examprep.app.data.MARKING_CHOICES
import com.examprep.app.data.formatMark
import com.examprep.app.data.formatMarking
import com.examprep.app.data.formatMinutes
import com.examprep.app.data.patternSummary
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.daysLeft
import com.examprep.app.ui.common.formatWhen
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// ============================ My exams ============================

class ExamsViewModel(private val repo: ExamRepository) : ViewModel() {
    val summaries: StateFlow<List<ExamSummary>?> =
        repo.examSummaries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val active: StateFlow<ExamEntity?> = repo.activeExam

    fun switch(id: Long) = repo.switchExam(id)
    fun delete(id: Long) = viewModelScope.launch { repo.deleteExam(id) }
}

@Composable
fun ExamsScreen(onBack: () -> Unit, onAdd: () -> Unit, onEdit: (Long) -> Unit) {
    val vm = appViewModel { ExamsViewModel(it) }
    val list by vm.summaries.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }

    AppScaffold(
        title = "My exams",
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add exam") })
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Each exam has its own folders, PDFs, practice, tests and report card. Switching changes the whole app to that exam.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(list.orEmpty(), key = { it.exam.id }) { s ->
                ExamCard(
                    s,
                    isActive = s.exam.id == active?.id,
                    onSwitch = { vm.switch(s.exam.id); onBack() },
                    onEdit = { onEdit(s.exam.id) },
                    onDelete = { deleting = s.exam.id },
                )
            }
        }
    }

    deleting?.let { id ->
        val s = list?.firstOrNull { it.exam.id == id }
        val onlyOne = (list?.size ?: 0) <= 1
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${s?.exam?.name}\"?") },
            text = {
                Text(
                    "Its ${s?.folderCount ?: 0} folders, PDFs, questions, answers and tests will be removed from this phone." +
                        if (onlyOne) " It's your only exam, so you'll set up a new one next." else "",
                )
            },
            confirmButton = { TextButton(onClick = { vm.delete(id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ExamCard(s: ExamSummary, isActive: Boolean, onSwitch: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val e = s.exam
    val colors = if (isActive) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()
    Card(colors = colors, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 10.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.titleMedium)
                    if (isActive) Text("Active now", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete exam") }
            }
            Text(e.patternSummary(), style = MaterialTheme.typography.bodySmall)
            Text(
                "${s.folderCount} folder${if (s.folderCount == 1) "" else "s"} · ${s.questionCount} question${if (s.questionCount == 1) "" else "s"}" +
                    (s.lastStudied?.let { " · studied ${formatWhen(it)}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            daysLeft(e.examDate)?.let { d ->
                Text(
                    when {
                        d > 1 -> "$d days to go"
                        d == 1L -> "Tomorrow"
                        d == 0L -> "Today"
                        else -> "Exam date passed"
                    } + " · " + formatDay(e.examDate!!),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                if (!isActive) Button(onClick = onSwitch) { Text("Switch to this exam") }
                OutlinedButton(onClick = onEdit) { Text("Edit format") }
            }
        }
    }
}

private fun formatDay(utcMidnightMs: Long): String =
    LocalDate.ofEpochDay(utcMidnightMs / 86_400_000L).format(DateTimeFormatter.ofPattern("d MMM yyyy"))

// ============================ set up / edit an exam ============================

class ExamSetupViewModel(private val repo: ExamRepository) : ViewModel() {
    suspend fun load(id: Long): ExamEntity? = repo.getExam(id)
    suspend fun create(exam: ExamEntity, subjects: List<String>) = repo.createExam(exam, subjects)
    suspend fun update(exam: ExamEntity) = repo.updateExam(exam)
}

private enum class Step { PRESET, FORMAT, SUBJECTS }

/** "1/3" → 0.333…, "0.25" → 0.25, "4" → 4.0 */
private fun parseNumber(text: String): Double? {
    val t = text.trim().replace(',', '.')
    val parts = t.split('/')
    return if (parts.size == 2) {
        val a = parts[0].trim().toDoubleOrNull(); val b = parts[1].trim().toDoubleOrNull()
        if (a != null && b != null && b != 0.0) a / b else null
    } else t.toDoubleOrNull()
}

/** Text for a marks field: thirds as fractions ("1/3", "2/3") so INI-CET's −⅓ round-trips exactly. */
private fun markText(v: Double): String {
    val thirds = Math.round(v * 3)
    return if (kotlin.math.abs(v * 3 - thirds) < 1e-6 && thirds % 3 != 0L) "$thirds/3" else formatMark(v)
}

/**
 * New exam (preset → format → subject folders) or editing one (format only). With [firstRun] it is
 * the welcome screen shown on a fresh install, with a "Skip" that sets up NEET-PG with defaults.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExamSetupScreen(editId: Long?, firstRun: Boolean, onDone: () -> Unit, onCancel: (() -> Unit)?) {
    val vm = appViewModel { ExamSetupViewModel(it) }
    val scope = rememberCoroutineScope()

    var step by rememberSaveable { mutableStateOf(if (editId == null) Step.PRESET else Step.FORMAT) }
    var presetName by rememberSaveable { mutableStateOf(ExamPreset.NEET_PG.name) }
    var name by rememberSaveable { mutableStateOf("") }
    var correct by rememberSaveable { mutableStateOf("4") }
    var wrong by rememberSaveable { mutableStateOf("1") } // marks LOST per wrong answer (positive)
    var questions by rememberSaveable { mutableStateOf("180") }
    var minutes by rememberSaveable { mutableStateOf("210") }
    var options by rememberSaveable { mutableIntStateOf(4) }
    var examDate by rememberSaveable { mutableStateOf<Long?>(null) }
    var related by rememberSaveable { mutableStateOf(true) }
    var subjects by rememberSaveable { mutableStateOf(listOf<String>()) }
    var editing by remember { mutableStateOf<ExamEntity?>(null) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var loaded by rememberSaveable { mutableStateOf(false) }

    fun applyPreset(p: ExamPreset) {
        presetName = p.name
        name = if (p == ExamPreset.CUSTOM) "" else p.label
        correct = markText(p.marksCorrect)
        wrong = markText(-p.marksWrong)
        questions = p.paperQuestions.toString()
        minutes = p.paperMinutes.toString()
        options = p.optionsPerQuestion
        related = p.medical
        subjects = p.subjects
    }

    LaunchedEffect(editId) {
        if (editId != null && !loaded) {
            vm.load(editId)?.let { e ->
                editing = e
                presetName = e.preset
                name = e.name
                correct = markText(e.marksCorrect)
                wrong = markText(-e.marksWrong)
                questions = e.paperQuestions.toString()
                minutes = e.paperMinutes.toString()
                options = e.optionsPerQuestion
                examDate = e.examDate
                related = e.relatedTerms
            }
            loaded = true
        }
    }

    val preset = ExamPreset.of(presetName)
    val mc = parseNumber(correct)?.takeIf { it > 0 }
    val mw = parseNumber(wrong)?.takeIf { it >= 0 }
    val q = questions.trim().toIntOrNull()?.takeIf { it in 1..1000 }
    val m = minutes.trim().toIntOrNull()?.takeIf { it in 1..1000 }
    val formValid = name.isNotBlank() && mc != null && mw != null && q != null && m != null

    fun buildExam(): ExamEntity {
        val base = editing ?: preset.toExam(name.trim())
        return base.copy(
            name = name.trim(), preset = preset.name, marksCorrect = mc!!, marksWrong = -mw!!,
            paperQuestions = q!!, paperMinutes = m!!, optionsPerQuestion = options, examDate = examDate, relatedTerms = related,
        )
    }

    fun finish(withSubjects: List<String>) = scope.launch {
        val e = buildExam()
        if (editing != null) vm.update(e) else vm.create(e, withSubjects)
        onDone()
    }

    val back: () -> Unit = {
        when {
            step == Step.SUBJECTS -> step = Step.FORMAT
            step == Step.FORMAT && editId == null -> step = Step.PRESET
            else -> onCancel?.invoke()
        }
    }
    BackHandler(enabled = onCancel != null || step != Step.PRESET) { back() }

    val title = when {
        editId != null -> "Edit exam"
        step == Step.PRESET && firstRun -> "Welcome to ExamPrep"
        step == Step.PRESET -> "Add an exam"
        step == Step.FORMAT -> "Exam format"
        else -> "Subject folders"
    }

    AppScaffold(
        title = title,
        navigationIcon = {
            if (onCancel != null || step != Step.PRESET) IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        },
    ) { padding ->
        // key(step): each step starts scrolled to the top.
        key(step) { Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (step) {
                Step.PRESET -> {
                    Text("What are you preparing for?", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "You can add more exams later and switch between them. Each one keeps its own PDFs, practice and report card.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Medical", style = MaterialTheme.typography.titleSmall)
                    ExamPreset.entries.filter { it.medical }.forEach { p ->
                        PresetCard(p) { applyPreset(p); step = Step.FORMAT }
                    }
                    Text("Other", style = MaterialTheme.typography.titleSmall)
                    PresetCard(ExamPreset.CUSTOM) { applyPreset(ExamPreset.CUSTOM); step = Step.FORMAT }
                    if (firstRun) {
                        TextButton(onClick = {
                            scope.launch { vm.create(ExamPreset.NEET_PG.toExam(), emptyList()); onDone() }
                        }) { Text("Skip: set up NEET-PG with the default format") }
                    }
                }

                Step.FORMAT -> {
                    if (preset != ExamPreset.CUSTOM) {
                        Text(
                            "Filled in from the usual ${preset.label} pattern. Exam patterns change, so check the latest official notice and edit anything below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(name, { name = it }, label = { Text("Exam name") }, singleLine = true,
                        placeholder = { Text("e.g. NEET-PG 2027, UPSC Prelims") }, modifier = Modifier.fillMaxWidth())

                    Text("Marking", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MARKING_CHOICES.forEach { (c, w) ->
                            FilterChip(
                                selected = mc == c && mw != null && kotlin.math.abs(mw + w) < 1e-6,
                                onClick = { correct = markText(c); wrong = markText(-w) },
                                label = { Text(formatMarking(c, w)) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(correct, { correct = it }, label = { Text("Marks per right answer") }, singleLine = true,
                            isError = mc == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), modifier = Modifier.weight(1f))
                        OutlinedTextField(wrong, { wrong = it }, label = { Text("Marks lost per wrong") }, singleLine = true,
                            isError = mw == null, supportingText = { Text("0 = none · 1/3 works") }, modifier = Modifier.weight(1f))
                    }

                    Text("Full paper", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(questions, { questions = it }, label = { Text("Questions") }, singleLine = true, isError = q == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(minutes, { minutes = it }, label = { Text("Minutes") }, singleLine = true, isError = m == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    }
                    if (q != null && m != null) {
                        Text(
                            "${formatMinutes(m)} for $q questions: about ${m * 60 / q} seconds per question. Tests use this pace by default.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Text("Options per question", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(4, 5).forEach { n -> FilterChip(selected = options == n, onClick = { options = n }, label = { Text("$n options") }) }
                    }

                    Text("Exam date (optional)", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pickingDate = true }) { Text(examDate?.let { formatDay(it) } ?: "Set date") }
                        examDate?.let { d ->
                            daysLeft(d)?.takeIf { it >= 0 }?.let { Text("$it days to go", style = MaterialTheme.typography.bodySmall) }
                            TextButton(onClick = { examDate = null }) { Text("Clear") }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Medical related terms in search", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "\"bones\" also finds osteo…, fracture…, femur…. Turn off for non-medical exams.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = related, onCheckedChange = { related = it })
                    }

                    Spacer(Modifier.height(4.dp))
                    val hasSubjects = editId == null && preset.subjects.isNotEmpty()
                    Button(
                        onClick = { if (hasSubjects) step = Step.SUBJECTS else finish(emptyList()) },
                        enabled = formValid,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (editId != null) "Save" else if (hasSubjects) "Next" else "Create exam") }
                }

                Step.SUBJECTS -> {
                    Text(
                        "Make a folder for each subject now? You can rename, add or delete folders later in Library.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { subjects = preset.subjects }) { Text("Select all") }
                        TextButton(onClick = { subjects = emptyList() }) { Text("Select none") }
                    }
                    preset.subjects.forEach { sub ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = sub in subjects, onCheckedChange = { on -> subjects = if (on) subjects + sub else subjects - sub })
                            Text(sub)
                        }
                    }
                    Button(onClick = { finish(preset.subjects.filter { it in subjects }) }, enabled = formValid, modifier = Modifier.fillMaxWidth()) {
                        Text(if (subjects.isEmpty()) "Create exam" else "Create exam with ${subjects.size} folders")
                    }
                }
            }
        } }
    }

    if (pickingDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = examDate)
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = { TextButton(onClick = { examDate = state.selectedDateMillis; pickingDate = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun PresetCard(p: ExamPreset, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(p.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Full-screen first-launch setup (no navigation bar), shown when there are no exams yet. */
@Composable
fun FirstRunSetup() {
    Column(Modifier.fillMaxSize()) {
        ExamSetupScreen(editId = null, firstRun = true, onDone = {}, onCancel = null)
    }
}
