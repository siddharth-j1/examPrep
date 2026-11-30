package com.examprep.app.ui.test

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.FolderPoolCount
import com.examprep.app.data.TestSessionEntity
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.EmptyState
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.formatClock
import com.examprep.app.ui.common.formatDuration
import com.examprep.app.ui.common.formatWhen
import com.examprep.app.ui.common.rememberSnackbarHost
import com.examprep.parser.TopicSearch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val COUNTS = listOf(10, 20, 50, 100, 180)

private enum class TimerChoice(val label: String, val secondsPerQuestion: Int?) {
    OFF("No timer", null),
    NEET_PG("70 s / question (NEET-PG pace)", 70),
    FAST("45 s / question", 45),
}

private enum class Marking(val label: String, val correct: Int, val wrong: Int) {
    NEET_PG("+4 / −1 (NEET-PG)", 4, -1),
    SIMPLE("+1 / 0", 1, 0),
}

class TestSetupViewModel(private val repo: ExamRepository) : ViewModel() {
    val folders: StateFlow<List<FolderPoolCount>?> =
        repo.poolByFolder().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val inProgress: StateFlow<List<TestSessionEntity>> =
        repo.inProgressTests().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun available(folderIds: List<Long>?, topic: String?): Int = repo.countAvailable(folderIds, topic)

    suspend fun create(
        count: Int, folderIds: List<Long>?, topic: String?, title: String,
        secondsPerQuestion: Int?, correct: Int, wrong: Int,
    ): Long? = repo.createTest(count, folderIds, topic, title, secondsPerQuestion, correct, wrong)

    fun discard(id: Long) = viewModelScope.launch { repo.discardTest(id) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TestSetupScreen(initialTopic: String?, onStart: (Long) -> Unit) {
    val vm = appViewModel { TestSetupViewModel(it) }
    val folders by vm.folders.collectAsStateWithLifecycle()
    val inProgress by vm.inProgress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = rememberSnackbarHost()

    var selected by rememberSaveable { mutableStateOf(listOf<Long>()) } // empty = all active folders
    var topic by rememberSaveable { mutableStateOf(initialTopic.orEmpty()) }
    var count by rememberSaveable { mutableIntStateOf(20) }
    var timer by rememberSaveable { mutableStateOf(TimerChoice.NEET_PG) }
    var marking by rememberSaveable { mutableStateOf(Marking.NEET_PG) }
    var available by rememberSaveable { mutableIntStateOf(-1) }
    var discarding by rememberSaveable { mutableStateOf<Long?>(null) }

    val list = folders
    val folderIds = selected.ifEmpty { null }
    val topicOrNull = topic.trim().ifEmpty { null }
    LaunchedEffect(selected, topicOrNull, list) {
        delay(250) // debounce typing
        available = vm.available(folderIds, topicOrNull)
    }

    AppScaffold(title = "Test", snackbarHostState = snackbar) { padding ->
        if (list == null) return@AppScaffold
        if (list.isEmpty() && inProgress.isEmpty()) {
            EmptyState("No questions available", "Import a PDF in Library, or unlock a folder.", Modifier.padding(padding))
            return@AppScaffold
        }
        val actual = if (available < 0) 0 else minOf(count, available)

        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (inProgress.isNotEmpty()) {
                Text("Paused tests", style = MaterialTheme.typography.titleMedium)
                inProgress.forEach { s -> PausedTestCard(s, onResume = { onStart(s.id) }, onDiscard = { discarding = s.id }) }
            }
            if (list.isNotEmpty()) {
                Text("New test", style = MaterialTheme.typography.titleMedium)
                Section("Questions from") {
                    FilterChip(selected = selected.isEmpty(), onClick = { selected = emptyList() }, label = { Text("All active folders") })
                    list.forEach { f ->
                        FilterChip(
                            selected = f.folderId in selected,
                            onClick = { selected = if (f.folderId in selected) selected - f.folderId else selected + f.folderId },
                            label = { Text("${f.folderName} (${f.count})") },
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Topic (optional)", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = topic,
                        onValueChange = { topic = it },
                        singleLine = true,
                        placeholder = { Text("e.g. bones, kidney, pregnancy") },
                        trailingIcon = {
                            if (topic.isNotEmpty()) IconButton(onClick = { topic = "" }) { Icon(Icons.Filled.Clear, "Clear topic") }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    topicOrNull?.let { t ->
                        val related = TopicSearch.build(t).related
                        Text(
                            "Questions about \"$t\" from the folders above" +
                                if (related.isNotEmpty()) ", including ${related.take(5).joinToString(", ") { "$it…" }}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Section("Number of questions") {
                    COUNTS.forEach { n -> FilterChip(selected = count == n, onClick = { count = n }, label = { Text("$n") }) }
                }
                Section("Timer") {
                    TimerChoice.entries.forEach { t -> FilterChip(selected = timer == t, onClick = { timer = t }, label = { Text(t.label) }) }
                }
                Section("Marking") {
                    Marking.entries.forEach { m -> FilterChip(selected = marking == m, onClick = { marking = m }, label = { Text(m.label) }) }
                }
                val timeText = timer.secondsPerQuestion?.let { " · " + formatDuration(it * actual * 1000L) } ?: ""
                Text(
                    when {
                        available < 0 -> "Counting…"
                        available == 0 -> "No questions match" + if (topicOrNull != null) " \"$topicOrNull\"" else ""
                        else -> "$actual question${if (actual == 1) "" else "s"}$timeText" +
                            if (count > available) " (only $available available)" else ""
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = {
                        scope.launch {
                            val where = if (selected.isEmpty()) "All folders" else list.filter { it.folderId in selected }.joinToString(", ") { it.folderName }
                            val title = where + (topicOrNull?.let { " · $it" } ?: "")
                            val id = vm.create(actual, folderIds, topicOrNull, title, timer.secondsPerQuestion, marking.correct, marking.wrong)
                            if (id != null) onStart(id) else snackbar.showSnackbar("No questions available")
                        }
                    },
                    enabled = actual > 0,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Start test") }
            }
        }
    }

    discarding?.let { id ->
        AlertDialog(
            onDismissRequest = { discarding = null },
            title = { Text("Discard this paused test?") },
            text = { Text("Its answers won't be saved or counted in your report.") },
            confirmButton = { TextButton(onClick = { vm.discard(id); discarding = null }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { discarding = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PausedTestCard(s: TestSessionEntity, onResume: () -> Unit, onDiscard: () -> Unit) {
    val n = s.questionIds.size
    val answered = s.answers.count { it >= 0 }
    val left = s.timeLimitSec?.let { formatClock(((it * 1000L - s.elapsedMs) / 1000).toInt()) + " left" } ?: "untimed"
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.title.ifEmpty { "Test" }, style = MaterialTheme.typography.titleSmall)
            Text(
                "$answered of $n answered · $left · started ${formatWhen(s.startedAt)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onResume) { Text("Resume") }
                OutlinedButton(onClick = onDiscard) { Text("Discard") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}
