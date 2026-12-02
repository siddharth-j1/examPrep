package com.examprep.app.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.SearchHit
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.EmptyState
import com.examprep.app.ui.common.ExplanationBlock
import com.examprep.app.ui.common.QuestionBlock
import com.examprep.app.ui.common.QuestionPlaceRow
import com.examprep.app.ui.common.appViewModel
import com.examprep.parser.TopicSearch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val EXAMPLES = listOf("bones", "heart", "kidney", "pregnancy", "child", "infection", "drug", "eye")

data class SearchUiState(
    val text: String = "",
    val related: Boolean = true,
    val includeLocked: Boolean = false,
    val searching: Boolean = false,
    val result: ExamRepository.SearchResult? = null,
) {
    /** The topic as Practice/Test should use it: quoted = exact words only. */
    val topic: String get() = if (related) text.trim() else TopicSearch.exact(text)
    val visibleHits: List<SearchHit> get() = result?.hits.orEmpty().filter { includeLocked || !it.locked }
    val activeCount: Int get() = result?.hits.orEmpty().count { !it.locked }
}

class SearchViewModel(private val repo: ExamRepository) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null
    val exam = repo.activeExam

    init {
        // Each exam decides whether medical related terms are on; re-run the search when the exam changes.
        viewModelScope.launch {
            repo.activeExam.filterNotNull().distinctUntilChangedBy { it.id }.collect { e ->
                _state.update { it.copy(related = e.relatedTerms) }
                schedule(0)
            }
        }
    }

    fun onText(text: String) {
        _state.update { it.copy(text = text) }
        schedule(300)
    }

    fun setRelated(on: Boolean) {
        _state.update { it.copy(related = on) }
        schedule(0)
    }

    fun setIncludeLocked(on: Boolean) = _state.update { it.copy(includeLocked = on) }

    private fun schedule(debounceMs: Long) {
        job?.cancel()
        job = viewModelScope.launch {
            delay(debounceMs)
            val s = _state.value
            if (s.text.isBlank()) {
                _state.update { it.copy(result = null, searching = false) }
                return@launch
            }
            _state.update { it.copy(searching = true) }
            val r = repo.search(s.text, s.related)
            _state.update { it.copy(result = r, searching = false) }
        }
    }

    /** Focus the Practice screen on this topic. */
    fun practise() = repo.setPracticeTopic(_state.value.topic)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(onPractise: () -> Unit, onTest: (String) -> Unit) {
    val vm = appViewModel { SearchViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val exam by vm.exam.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var open by rememberSaveable { mutableStateOf(setOf<Long>()) }

    AppScaffold(title = "Search", showExam = true) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                OutlinedTextField(
                    value = state.text,
                    onValueChange = vm::onText,
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (state.text.isNotEmpty()) IconButton(onClick = { vm.onText("") }) { Icon(Icons.Filled.Clear, "Clear") } },
                    placeholder = { Text("Topic, e.g. bones") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = state.related, onClick = { vm.setRelated(!state.related) }, label = { Text("Related terms") })
                    FilterChip(selected = state.includeLocked, onClick = { vm.setIncludeLocked(!state.includeLocked) }, label = { Text("Show locked folders") })
                }
            }
            if (state.searching) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

            val result = state.result
            if (result == null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val medical = exam?.relatedTerms == true
                        Text(
                            if (medical) "Find questions about a topic across all your PDFs. Related terms are included, so \"bones\" also finds osteomyelitis, fractures and the femur."
                            else "Find questions about a topic across all your PDFs for this exam. Type a word from the questions or explanations.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (medical) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                EXAMPLES.forEach { e -> SuggestionChip(onClick = { vm.onText(e) }, label = { Text(e) }) }
                            }
                        }
                    }
                }
            } else {
                item { Summary(state, onPractise = { vm.practise(); onPractise() }, onTest = { onTest(state.topic) }) }
                val hits = state.visibleHits
                if (hits.isEmpty() && !state.searching) {
                    item {
                        Box(Modifier.height(240.dp)) {
                            EmptyState(
                                "Nothing about \"${state.text.trim()}\"",
                                if (state.related) "Try a broader word." else "Turn on Related terms to widen the search.",
                            )
                        }
                    }
                }
                items(hits, key = { it.question.id }) { hit ->
                    HitCard(hit, result.query.prefixes, expanded = hit.question.id in open) {
                        open = if (hit.question.id in open) open - hit.question.id else open + hit.question.id
                    }
                }
            }
        }
    }
}

@Composable
private fun Summary(state: SearchUiState, onPractise: () -> Unit, onTest: () -> Unit) {
    val result = state.result ?: return
    val hits = state.visibleHits
    val byFolder = hits.groupingBy { it.folderName }.eachCount().entries.joinToString(" · ") { "${it.key} (${it.value})" }
    val locked = result.hits.count { it.locked }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "${hits.size} question${if (hits.size == 1) "" else "s"}" + if (byFolder.isNotEmpty()) " · $byFolder" else "",
            style = MaterialTheme.typography.titleSmall,
        )
        if (state.related && result.query.related.isNotEmpty()) {
            Text(
                "Also matching: " + result.query.related.joinToString(", ") { "$it…" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (locked > 0 && !state.includeLocked) {
            Text(
                "$locked more in locked folders (not used for practice or tests).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.activeCount > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPractise) { Text("Practise these") }
                OutlinedButton(onClick = onTest) { Text("Test on these") }
            }
        }
    }
}

@Composable
private fun HitCard(hit: SearchHit, prefixes: List<String>, expanded: Boolean, onToggle: () -> Unit) {
    val q = hit.question
    Card(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hit.locked) Icon(Icons.Filled.Lock, "Locked", Modifier.padding(end = 4.dp).height(14.dp), tint = MaterialTheme.colorScheme.tertiary)
                Text(
                    "${hit.folderName}${q.topic?.let { " · $it" } ?: ""} · ${hit.docName.removeSuffix(".pdf")} · Q${q.number}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (!expanded) {
                Text(highlight(q.stem, prefixes), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (TopicSearch.score(prefixes, q.stem, q.options, emptyList()) == 0) {
                    Text(
                        "Topic mentioned in the explanation",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                QuestionBlock(
                    label = "Answer shown in green",
                    stem = q.stem,
                    options = q.options,
                    chosen = null,
                    answerIndex = q.answerIndex,
                    reveal = true,
                    onChoose = null,
                    images = q.images,
                    optionImages = q.optionImages,
                )
                ExplanationBlock(q.sections, images = q.explanationImages)
                QuestionPlaceRow(q.id)
            }
        }
    }
}

/** Bold the words that matched the search (text keeps its normal color). */
private fun highlight(text: String, prefixes: List<String>): AnnotatedString {
    if (prefixes.isEmpty()) return AnnotatedString(text)
    val rx = Regex("""\b(?:${prefixes.joinToString("|") { Regex.escape(it) }})[\p{L}\p{N}]*""", RegexOption.IGNORE_CASE)
    return buildAnnotatedString {
        var last = 0
        rx.findAll(text).forEach { m ->
            append(text.substring(last, m.range.first))
            pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
            append(m.value)
            pop()
            last = m.range.last + 1
        }
        append(text.substring(last))
    }
}
