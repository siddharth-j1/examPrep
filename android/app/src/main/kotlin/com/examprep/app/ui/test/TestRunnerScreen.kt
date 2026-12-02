package com.examprep.app.ui.test

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.AttemptEntity
import com.examprep.app.data.AttemptMode
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.QuestionEntity
import com.examprep.app.data.TestSessionEntity
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.QuestionBlock
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.formatClock
import com.examprep.app.ui.theme.LocalAnswerColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class RunnerState(
    val loading: Boolean = true,
    val title: String = "",
    val questions: List<QuestionEntity> = emptyList(),
    val current: Int = 0,
    /** Chosen option per question, -1 = unanswered. */
    val answers: List<Int> = emptyList(),
    val marked: Set<Int> = emptySet(),
    val remainingSec: Int? = null,
    val finished: Boolean = false,
) {
    val answeredCount: Int get() = answers.count { it >= 0 }
    fun answer(i: Int): Int? = answers.getOrNull(i)?.takeIf { it >= 0 }
}

/**
 * Runs one test. The clock only runs while the screen is in front (ON_START → resume, ON_STOP →
 * pause), and every change is saved to the session row, so leaving the screen, pressing back or
 * Android killing the app all leave a paused test that can be resumed from the Test tab.
 */
class TestRunnerViewModel(private val repo: ExamRepository, private val sessionId: Long) : ViewModel() {
    private val _state = MutableStateFlow(RunnerState())
    val state: StateFlow<RunnerState> = _state.asStateFlow()

    private var session: TestSessionEntity? = null
    private var timeSpent = LongArray(0)
    private var elapsedMs = 0L
    private var wantRunning = false
    private var running = false
    private var lastTick = 0L
    private var submitting = false
    private var ticksSinceSave = 0

    init {
        viewModelScope.launch {
            val s = repo.session(sessionId) ?: return@launch
            if (s.endedAt != null) {
                _state.update { it.copy(loading = false, finished = true) }
                return@launch
            }
            val qs = repo.questionsInOrder(s.questionIds)
            // If a PDF was deleted while the test was paused, keep only the questions still present.
            val present = qs.map { it.id }.toSet()
            val keep = s.questionIds.indices.filter { s.questionIds[it] in present }
            session = s.copy(questionIds = keep.map { s.questionIds[it] })
            timeSpent = LongArray(keep.size) { s.timeSpentMs.getOrElse(keep[it]) { 0L } }
            elapsedMs = s.elapsedMs
            _state.value = RunnerState(
                loading = false,
                title = s.title,
                questions = qs,
                current = keep.indexOf(s.currentIndex).coerceAtLeast(0),
                answers = keep.map { s.answers.getOrElse(it) { -1 } },
                marked = s.marked.mapNotNull { m -> keep.indexOf(m).takeIf { it >= 0 } }.toSet(),
                remainingSec = remaining(),
            )
            if (wantRunning) startClock()
            while (isActive) {
                delay(1_000)
                tick()
            }
        }
    }

    private fun remaining(): Int? = session?.timeLimitSec?.let { ((it * 1000L - elapsedMs + 999) / 1000).toInt() }

    private fun startClock() {
        if (running || session == null || _state.value.finished) return
        running = true
        lastTick = SystemClock.elapsedRealtime()
    }

    /** Adds the time since the last tick to the clock and to the current question. */
    private fun account() {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        val d = now - lastTick
        lastTick = now
        elapsedMs += d
        val i = _state.value.current
        if (i in timeSpent.indices) timeSpent[i] += d
    }

    private fun tick() {
        if (!running || submitting) return
        account()
        val r = remaining()
        _state.update { it.copy(remainingSec = r) }
        if (r != null && r <= 0) {
            submit()
            return
        }
        if (++ticksSinceSave >= 10) save() // keep the clock safe if the app is killed
    }

    fun resume() {
        wantRunning = true
        startClock()
    }

    fun pause() {
        wantRunning = false
        account()
        running = false
        save()
    }

    private fun save() {
        val s = session ?: return
        if (submitting || _state.value.finished) return
        ticksSinceSave = 0
        val st = _state.value
        val snapshot = s.copy(
            answers = st.answers,
            marked = st.marked.sorted(),
            currentIndex = st.current,
            timeSpentMs = timeSpent.toList(),
            elapsedMs = elapsedMs,
        )
        session = snapshot
        repo.saveProgress(snapshot)
    }

    fun choose(option: Int) {
        _state.update { s ->
            val cur = s.answers.getOrNull(s.current) ?: return@update s
            s.copy(answers = s.answers.toMutableList().also { it[s.current] = if (cur == option) -1 else option })
        }
        save()
    }

    fun goTo(index: Int) {
        val s = _state.value
        if (index !in s.questions.indices || index == s.current) return
        account()
        _state.update { it.copy(current = index) }
        save()
    }

    fun toggleMark() {
        _state.update { s -> s.copy(marked = if (s.current in s.marked) s.marked - s.current else s.marked + s.current) }
        save()
    }

    fun submit() {
        val s = session ?: return
        if (submitting) return
        submitting = true
        account()
        running = false
        val st = _state.value
        viewModelScope.launch {
            val attempts = st.questions.mapIndexed { i, q ->
                val chosen = st.answer(i)
                AttemptEntity(
                    questionId = q.id,
                    sessionId = sessionId,
                    mode = AttemptMode.TEST,
                    chosenIndex = chosen,
                    correct = chosen != null && chosen == q.answerIndex,
                    timeMs = timeSpent.getOrElse(i) { 0L },
                )
            }
            repo.submitTest(
                s.copy(
                    answers = st.answers,
                    marked = st.marked.sorted(),
                    currentIndex = st.current,
                    timeSpentMs = timeSpent.toList(),
                    elapsedMs = elapsedMs,
                ),
                attempts,
            )
            _state.update { it.copy(finished = true) }
        }
    }
}

@Composable
fun TestRunnerScreen(sessionId: Long, onFinished: (Long) -> Unit, onExit: () -> Unit) {
    val vm = appViewModel { TestRunnerViewModel(it, sessionId) }
    val state by vm.state.collectAsStateWithLifecycle()
    var confirmSubmit by rememberSaveable { mutableStateOf(false) }

    // The clock runs only while this screen is visible.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.resume() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.pause() }
    LaunchedEffect(state.finished) { if (state.finished) onFinished(sessionId) }
    // Back = pause and leave; the test waits under "Paused tests" on the Test tab.
    BackHandler(enabled = !state.finished) {
        vm.pause()
        onExit()
    }

    if (state.loading || state.questions.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val n = state.questions.size
    val q = state.questions[state.current]
    val lowTime = (state.remainingSec ?: Int.MAX_VALUE) < 60

    AppScaffold(
        title = "Q ${state.current + 1} / $n",
        actions = {
            state.remainingSec?.let {
                Text(
                    formatClock(it),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (lowTime) LocalAnswerColors.current.wrong else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            TextButton(onClick = { vm.pause(); onExit() }) { Text("Pause") }
            TextButton(onClick = { confirmSubmit = true }) { Text("Submit") }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { vm.goTo(state.current - 1) }, enabled = state.current > 0, modifier = Modifier.weight(1f)) { Text("Previous") }
                    OutlinedButton(onClick = vm::toggleMark, modifier = Modifier.weight(1f)) {
                        Text(if (state.current in state.marked) "Unmark" else "Mark")
                    }
                    if (state.current < n - 1) {
                        Button(onClick = { vm.goTo(state.current + 1) }, modifier = Modifier.weight(1f)) { Text("Next") }
                    } else {
                        Button(onClick = { confirmSubmit = true }, modifier = Modifier.weight(1f)) { Text("Finish") }
                    }
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            if (maxWidth >= 840.dp) {
                Row(Modifier.fillMaxSize()) {
                    key(state.current) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp)) {
                            RunnerQuestion(state, q, vm::choose)
                        }
                    }
                    Surface(tonalElevation = 1.dp, modifier = Modifier.width(300.dp).fillMaxSize()) {
                        PaletteGrid(state, vm::goTo)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    PaletteRow(state, vm::goTo)
                    HorizontalDivider()
                    key(state.current) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                            RunnerQuestion(state, q, vm::choose)
                        }
                    }
                }
            }
        }
    }

    if (confirmSubmit) {
        val answered = state.answeredCount
        AlertDialog(
            onDismissRequest = { confirmSubmit = false },
            title = { Text("Submit test?") },
            text = {
                Text(
                    "Answered $answered of $n" +
                        (if (n - answered > 0) " · ${n - answered} unanswered" else "") +
                        (if (state.marked.isNotEmpty()) " · ${state.marked.size} marked for review" else "") +
                        "\n\nTo finish later instead, tap Pause or press back.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmSubmit = false; vm.submit() }) { Text("Submit") } },
            dismissButton = { TextButton(onClick = { confirmSubmit = false }) { Text("Keep going") } },
        )
    }
}

@Composable
private fun RunnerQuestion(state: RunnerState, q: QuestionEntity, onChoose: (Int) -> Unit) {
    QuestionBlock(
        label = "Q${state.current + 1}" + if (state.current in state.marked) " · marked for review" else "",
        stem = q.stem,
        options = q.options,
        chosen = state.answer(state.current),
        answerIndex = null,
        reveal = false,
        onChoose = onChoose,
        images = q.images,
        optionImages = q.optionImages,
    )
}

private enum class Cell { CURRENT, ANSWERED, MARKED, EMPTY }

private fun RunnerState.cell(i: Int) = when {
    i == current -> Cell.CURRENT
    i in marked -> Cell.MARKED
    answer(i) != null -> Cell.ANSWERED
    else -> Cell.EMPTY
}

@Composable
private fun PaletteDot(number: Int, cell: Cell, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (cell) {
        Cell.CURRENT -> scheme.primary to scheme.onPrimary
        Cell.ANSWERED -> scheme.secondaryContainer to scheme.onSecondaryContainer
        Cell.MARKED -> scheme.tertiary to scheme.onTertiary
        Cell.EMPTY -> Color.Transparent to scheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        border = if (cell == Cell.EMPTY) BorderStroke(1.dp, scheme.outline) else null,
        modifier = Modifier.size(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun PaletteRow(state: RunnerState, onGo: (Int) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.current) { listState.animateScrollToItem(maxOf(0, state.current - 3)) }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(state.questions) { i, _ -> PaletteDot(i + 1, state.cell(i)) { onGo(i) } }
    }
}

@Composable
private fun PaletteGrid(state: RunnerState, onGo: (Int) -> Unit) {
    Column(Modifier.padding(12.dp)) {
        Text(
            "${state.answeredCount} answered · ${state.marked.size} marked · ${state.questions.size - state.answeredCount} left",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(44.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(state.questions) { i, _ -> PaletteDot(i + 1, state.cell(i)) { onGo(i) } }
        }
    }
}
