package com.examprep.app.ui.practice

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.AttemptEntity
import com.examprep.app.data.AttemptMode
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.PoolQuestion
import com.examprep.app.data.Score
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.EmptyState
import com.examprep.app.ui.common.ExplanationBlock
import com.examprep.app.ui.common.QuestionBlock
import com.examprep.app.ui.common.QuestionPlaceRow
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.theme.LocalAnswerColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PracticeState(
    val loading: Boolean = true,
    val question: PoolQuestion? = null,
    val chosen: Int? = null,
    /** Topic focus from Search ("bones"), or null for all active questions. */
    val topic: String? = null,
    /** The exam the question was drawn from. */
    val examId: Long = -1,
)

data class Meter(val overall: Score = Score(), val lastFifty: Score = Score(), val today: Score = Score())

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PracticeViewModel(private val repo: ExamRepository) : ViewModel() {
    private val _state = MutableStateFlow(PracticeState())
    val state: StateFlow<PracticeState> = _state.asStateFlow()

    val meter: StateFlow<Meter> = combine(repo.overallScore(), repo.lastFiftyScore(), repo.todayScore(), ::Meter)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Meter())

    private var shownAt = 0L

    init {
        // Show a question as soon as the pool (or the topic's share of it) has one; start over when
        // the topic changes; clear the screen if everything gets locked.
        viewModelScope.launch {
            combine(repo.practiceTopic, repo.activeExam.filterNotNull().map { it.id }.distinctUntilChanged(), ::Pair)
                .flatMapLatest { (t, examId) -> repo.poolCount(t).map { n -> Triple(t, examId, n) } }
                .collect { (t, examId, n) ->
                    val s = _state.value
                    when {
                        t != s.topic || examId != s.examId -> {
                            _state.value = PracticeState(loading = n > 0, topic = t, examId = examId)
                            if (n > 0) next()
                        }
                        n == 0 && s.chosen == null -> _state.value = PracticeState(loading = false, topic = t, examId = examId)
                        n > 0 && s.question == null -> next()
                    }
                }
        }
    }

    fun next() {
        viewModelScope.launch {
            val s = _state.value
            val q = repo.nextQuickQuestion(excludeId = s.question?.question?.id ?: -1, topic = s.topic)
            _state.value = PracticeState(loading = false, question = q, topic = s.topic, examId = s.examId)
            shownAt = SystemClock.elapsedRealtime()
        }
    }

    fun clearTopic() = repo.setPracticeTopic(null)

    fun choose(index: Int) {
        val s = _state.value
        val q = s.question?.question ?: return
        if (s.chosen != null) return
        _state.update { it.copy(chosen = index) }
        viewModelScope.launch {
            repo.recordAttempt(
                AttemptEntity(
                    questionId = q.id,
                    sessionId = null,
                    mode = AttemptMode.QUICK,
                    chosenIndex = index,
                    correct = index == q.answerIndex,
                    timeMs = SystemClock.elapsedRealtime() - shownAt,
                ),
            )
        }
    }
}

@Composable
fun PracticeScreen() {
    val vm = appViewModel { PracticeViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val meter by vm.meter.collectAsStateWithLifecycle()

    AppScaffold(title = "Practice", showExam = true) { scaffoldPadding ->
      Column(Modifier.fillMaxSize().padding(scaffoldPadding)) {
        state.topic?.let { t ->
            InputChip(
                selected = true,
                onClick = vm::clearTopic,
                label = { Text("Topic: ${t.trim('"')}") },
                trailingIcon = { Icon(Icons.Filled.Clear, "Clear topic", Modifier.size(18.dp)) },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val padding = PaddingValues(0.dp)
        val q = state.question
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            q == null -> Column(Modifier.fillMaxSize().padding(padding)) {
                if (state.topic != null) {
                    EmptyState(
                        "No active questions about \"${state.topic!!.trim('"')}\"",
                        "Clear the topic to practise everything, or unlock the folder that has them.",
                        Modifier.weight(1f),
                    )
                } else {
                    EmptyState(
                        "No questions to practise",
                        "Import a PDF of MCQs in Library. If you already have, check that its folder isn't locked.",
                        Modifier.weight(1f),
                    )
                }
                MeterBar(meter)
            }
            // key(): each new question starts scrolled to the top.
            else -> key(q.question.id) { BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val wide = maxWidth >= 840.dp
                if (wide) {
                    // Tablet: question on the left, explanation + meter on the right.
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp)) {
                            PracticeQuestion(q, state.chosen, vm::choose)
                            NextButton(state.chosen != null, vm::next)
                        }
                        Column(Modifier.weight(1f).padding(20.dp)) {
                            Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                if (state.chosen != null) ExplanationBlock(q.question.sections, images = q.question.explanationImages)
                            }
                            MeterBar(meter)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PracticeQuestion(q, state.chosen, vm::choose)
                            if (state.chosen != null) ExplanationBlock(q.question.sections, images = q.question.explanationImages)
                            NextButton(state.chosen != null, vm::next)
                        }
                        MeterBar(meter)
                    }
                }
            } }
        }
      }
    }
}

@Composable
private fun PracticeQuestion(q: PoolQuestion, chosen: Int?, onChoose: (Int) -> Unit) {
    QuestionBlock(
        label = "${q.folderName} · ${q.docName.removeSuffix(".pdf")} · Q${q.question.number}",
        stem = q.question.stem,
        options = q.question.options,
        chosen = chosen,
        answerIndex = q.question.answerIndex,
        reveal = chosen != null,
        onChoose = if (chosen == null) onChoose else null,
        images = q.question.images,
        optionImages = q.question.optionImages,
    )
    QuestionPlaceRow(q.question.id)
}

@Composable
private fun NextButton(enabled: Boolean, onNext: () -> Unit) {
    Button(onClick = onNext, enabled = enabled, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(if (enabled) "Next question" else "Choose an answer")
    }
}

/** The accuracy meter: all answers, last 50 answers, and today's count. */
@Composable
fun MeterBar(meter: Meter, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), tonalElevation = 3.dp) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Gauge("Overall", meter.overall)
            Gauge("Last 50", meter.lastFifty)
            TodayStat(meter.today)
        }
    }
}

@Composable
private fun Gauge(label: String, score: Score) {
    val acc = score.accuracy
    val colors = LocalAnswerColors.current
    val color = when {
        acc == null -> MaterialTheme.colorScheme.outline
        acc >= 0.7f -> colors.correct
        acc >= 0.5f -> MaterialTheme.colorScheme.tertiary
        else -> colors.wrong
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { acc ?: 0f },
                modifier = Modifier.size(48.dp),
                color = color,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeWidth = 5.dp,
            )
            Text(
                acc?.let { "${(it * 100).toInt()}%" } ?: "–",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        Column(Modifier.padding(start = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(
                "${score.correct}/${score.total}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TodayStat(score: Score) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${score.total}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("today", style = MaterialTheme.typography.labelMedium)
    }
}
