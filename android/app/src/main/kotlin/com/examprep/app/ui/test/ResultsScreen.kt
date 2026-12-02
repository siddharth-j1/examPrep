package com.examprep.app.ui.test

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.QuestionEntity
import com.examprep.app.data.formatMarking
import com.examprep.app.data.formatScore
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.ExplanationBlock
import com.examprep.app.ui.common.QuestionBlock
import com.examprep.app.ui.common.QuestionPlaceRow
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.formatDuration
import com.examprep.app.ui.common.formatWhen
import com.examprep.app.ui.theme.LocalAnswerColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// Results of one finished test: summary + every question with your answer and the explanation.

data class ReviewItem(val index: Int, val question: QuestionEntity, val chosen: Int?, val timeMs: Long) {
    val correct get() = chosen != null && chosen == question.answerIndex
}

data class Results(
    val title: String,
    val endedAt: Long,
    val items: List<ReviewItem>,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
    val score: Double,
    val maxScore: Double,
    val marksCorrect: Double,
    val marksWrong: Double,
    val totalMs: Long,
    val avgAnsweredMs: Long,
)

class ResultsViewModel(private val repo: ExamRepository, private val sessionId: Long) : ViewModel() {
    private val _results = MutableStateFlow<Results?>(null)
    val results: StateFlow<Results?> = _results.asStateFlow()

    init {
        viewModelScope.launch {
            val s = repo.session(sessionId) ?: return@launch
            val qs = repo.questionsInOrder(s.questionIds)
            val byQ = repo.attemptsForSession(sessionId).associateBy { it.questionId }
            val items = qs.mapIndexed { i, q -> ReviewItem(i, q, byQ[q.id]?.chosenIndex, byQ[q.id]?.timeMs ?: 0) }
            val correct = items.count { it.correct }
            val skipped = items.count { it.chosen == null }
            val wrong = items.size - correct - skipped
            val answered = items.filter { it.chosen != null }
            _results.value = Results(
                title = s.title.ifEmpty { "Test" },
                endedAt = s.endedAt ?: System.currentTimeMillis(),
                items = items,
                correct = correct,
                wrong = wrong,
                skipped = skipped,
                score = correct * s.marksCorrect + wrong * s.marksWrong + skipped * s.marksSkipped,
                maxScore = items.size * s.marksCorrect,
                marksCorrect = s.marksCorrect,
                marksWrong = s.marksWrong,
                totalMs = s.activeMs, // paused time doesn't count
                avgAnsweredMs = if (answered.isEmpty()) 0 else answered.sumOf { it.timeMs } / answered.size,
            )
        }
    }
}

private enum class ResultFilter(val label: String) { ALL("All"), WRONG("Wrong"), SKIPPED("Skipped"), CORRECT("Correct") }

@Composable
fun ResultsScreen(sessionId: Long, onDone: () -> Unit) {
    val vm = appViewModel { ResultsViewModel(it, sessionId) }
    val results by vm.results.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(ResultFilter.ALL) }
    var open by rememberSaveable { mutableStateOf(setOf<Int>()) }
    BackHandler { onDone() }

    AppScaffold(title = "Results", actions = { TextButton(onClick = onDone) { Text("Done") } }) { padding ->
        val r = results ?: return@AppScaffold
        val shown = r.items.filter {
            when (filter) {
                ResultFilter.ALL -> true
                ResultFilter.WRONG -> it.chosen != null && !it.correct
                ResultFilter.SKIPPED -> it.chosen == null
                ResultFilter.CORRECT -> it.correct
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Summary(r) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResultFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) }) }
                }
            }
            if (shown.isEmpty()) item { Text("Nothing here.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(shown.size, key = { shown[it].index }) { k ->
                val item = shown[k]
                ResultRow(item, expanded = item.index in open) {
                    open = if (item.index in open) open - item.index else open + item.index
                }
            }
        }
    }
}

@Composable
private fun Summary(r: Results) {
    val colors = LocalAnswerColors.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${r.title} · ${formatWhen(r.endedAt)}", style = MaterialTheme.typography.labelLarge)
            Text(formatScore(r.score) + " / " + formatScore(r.maxScore), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text("Marking " + formatMarking(r.marksCorrect, r.marksWrong), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Stat("${r.correct}", "correct", colors.correct)
                Stat("${r.wrong}", "wrong", colors.wrong)
                Stat("${r.skipped}", "skipped", MaterialTheme.colorScheme.onPrimaryContainer)
            }
            val attempted = r.correct + r.wrong
            Text(
                "Accuracy " + (if (attempted == 0) "–" else "${r.correct * 100 / attempted}%") +
                    " · Time ${formatDuration(r.totalMs)} · ${formatDuration(r.avgAnsweredMs)} per answered question",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun Stat(value: String, label: String, color: Color) {
    Column {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ResultRow(item: ReviewItem, expanded: Boolean, onToggle: () -> Unit) {
    val colors = LocalAnswerColors.current
    val (mark, color) = when {
        item.chosen == null -> "–" to MaterialTheme.colorScheme.onSurfaceVariant
        item.correct -> "✓" to colors.correct
        else -> "✗" to colors.wrong
    }
    Card(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mark, color = color, style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(28.dp))
                Text(
                    "Q${item.index + 1}  " + item.question.stem,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(formatDuration(item.timeMs), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 8.dp))
            }
            if (expanded) {
                QuestionBlock(
                    label = if (item.chosen == null) "Not answered" else "Your answer: ${'A' + item.chosen}",
                    stem = "",
                    options = item.question.options,
                    chosen = item.chosen,
                    answerIndex = item.question.answerIndex,
                    reveal = true,
                    onChoose = null,
                    images = item.question.images,
                    optionImages = item.question.optionImages,
                )
                ExplanationBlock(item.question.sections, images = item.question.explanationImages)
                QuestionPlaceRow(item.question.id)
            }
        }
    }
}
