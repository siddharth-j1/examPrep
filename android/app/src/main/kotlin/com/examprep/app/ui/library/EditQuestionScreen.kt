package com.examprep.app.ui.library

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.QStatus
import com.examprep.app.data.QuestionDetail
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.PdfSnippet
import com.examprep.app.ui.common.QuestionImages
import com.examprep.app.ui.common.QuestionPlaceRow
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.flagLabel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class EditQuestionViewModel(private val repo: ExamRepository, questionId: Long) : ViewModel() {
    val detail: StateFlow<QuestionDetail?> =
        repo.questionDetail(questionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // The draft lives here so it survives rotation.
    // Observable, so the screen redraws once the draft is filled in.
    var loaded by mutableStateOf(false)
        private set
    var stem by mutableStateOf("")
    val options = mutableStateListOf<String>()
    val optionImages = mutableStateListOf<String>() // "" = no picture; same length as options
    var answer by mutableStateOf<Int?>(null)

    fun load(d: QuestionDetail) {
        if (loaded) return
        loaded = true
        stem = d.question.stem
        options.clear()
        options.addAll(d.question.options.ifEmpty { listOf("", "", "", "") })
        optionImages.clear()
        optionImages.addAll(options.indices.map { d.question.optionImages.getOrNull(it).orEmpty() })
        answer = d.question.answerIndex?.takeIf { it in options.indices }
    }

    fun addOption() {
        options.add("")
        optionImages.add("")
    }

    fun removeOption(i: Int) {
        options.removeAt(i)
        optionImages.removeAt(i)
        answer = answer?.let { a -> if (a == i) null else if (a > i) a - 1 else a }
    }

    val problems: List<String>
        get() = buildList {
            if (stem.isBlank()) add("Write the question")
            if (options.size < 2) add("Add at least two options")
            if (options.indices.any { options[it].isBlank() && optionImages[it].isEmpty() }) add("Fill in or remove empty options")
            if (answer == null) add("Tap the circle next to the correct option")
        }

    suspend fun save(d: QuestionDetail): Boolean =
        repo.saveCorrection(
            d.question.copy(
                stem = stem,
                options = options.toList(),
                optionImages = optionImages.toList().takeIf { o -> o.any { it.isNotEmpty() } } ?: emptyList(),
                answerIndex = answer,
            ),
        )

    suspend fun reject(d: QuestionDetail) = repo.setQuestionStatus(d.question.id, QStatus.REJECTED)
}

/**
 * Correct a question by hand: its text, its options (add, remove, fix), which one is right, and
 * where it is filed. The PDF's own answer and page are shown next to it.
 */
@Composable
fun EditQuestionScreen(questionId: Long, onBack: () -> Unit, onOpenPdf: (docId: Long, page: Int) -> Unit) {
    val vm = appViewModel { EditQuestionViewModel(it, questionId) }
    val detail by vm.detail.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(detail) { detail?.let(vm::load) }
    val d = detail

    AppScaffold(
        title = d?.let { "Correct Q${it.question.number}" } ?: "Correct question",
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
    ) { padding ->
        if (d == null || !vm.loaded) return@AppScaffold
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.widthIn(max = 900.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                d.question.flags.forEach {
                    Text("⚠ " + flagLabel(it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${d.docName} · page ${d.question.page}", style = MaterialTheme.typography.labelLarge)
                        d.question.answerText?.let {
                            Text("The PDF's answer: “$it”", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                PdfSnippet(d.question)
                QuestionImages(d.question.images)

                OutlinedTextField(
                    value = vm.stem,
                    onValueChange = { vm.stem = it },
                    label = { Text("Question") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Options · tap the circle next to the correct one",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                vm.options.forEachIndexed { i, text ->
                    vm.optionImages.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { pic ->
                        QuestionImages(listOf(pic), Modifier.padding(start = 48.dp, end = 48.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = vm.answer == i, onClick = { vm.answer = i })
                        OutlinedTextField(
                            value = text,
                            onValueChange = { vm.options[i] = it },
                            label = { Text("Option ${'A' + i}") },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { vm.removeOption(i) }, enabled = vm.options.size > 2) {
                            Icon(Icons.Filled.Close, "Remove option ${'A' + i}")
                        }
                    }
                }
                if (vm.options.size < 8) {
                    TextButton(onClick = { vm.addOption() }) {
                        Icon(Icons.Filled.Add, null)
                        Text("Add option")
                    }
                }

                Text("Subject and topic", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                QuestionPlaceRow(questionId)

                val problems = vm.problems
                if (problems.isNotEmpty()) {
                    Text(
                        "To use it in practice: " + problems.joinToString("; ").lowercase().replaceFirstChar { it.uppercase() } + ".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                vm.reject(d)
                                Toast.makeText(context, "Rejected: it won't be used", Toast.LENGTH_SHORT).show()
                                onBack()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Reject question") }
                    Button(
                        onClick = {
                            scope.launch {
                                val usable = vm.save(d)
                                Toast.makeText(
                                    context,
                                    if (usable) "Saved · it's in your practice pool" else "Saved · it stays in review until it's complete",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                onBack()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save") }
                }
            }
        }
    }
}
