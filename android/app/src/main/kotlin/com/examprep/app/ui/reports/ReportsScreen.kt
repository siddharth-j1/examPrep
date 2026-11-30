package com.examprep.app.ui.reports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamRepository
import com.examprep.app.data.FolderAccuracy
import com.examprep.app.data.Score
import com.examprep.app.data.TestSummary
import com.examprep.app.data.formatScore
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.EmptyState
import com.examprep.app.ui.common.appViewModel
import com.examprep.app.ui.common.formatDuration
import com.examprep.app.ui.common.formatWhen
import com.examprep.app.ui.theme.LocalAnswerColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val WEEKS = 18

data class ReportData(
    /** Finished tests, oldest first. */
    val tests: List<TestSummary>,
    val answeredPerDay: Map<Long, Int>,
    val testsPerDay: Map<Long, Int>,
    val folders: List<FolderAccuracy>,
    val overall: Score,
    val totalTimeMs: Long,
    /** Today as days since 1970 in local time. */
    val today: Long,
)

class ReportsViewModel(repo: ExamRepository) : ViewModel() {
    private val today = (System.currentTimeMillis() + repo.zoneOffsetMs()) / 86_400_000L
    private val since = (today - WEEKS * 7L - 7) * 86_400_000L - repo.zoneOffsetMs()

    val data: StateFlow<ReportData?> = combine(
        repo.finishedTests(),
        repo.answeredPerDay(since),
        repo.testsPerDay(since),
        repo.accuracyByFolder(),
        combine(repo.overallScore(), repo.totalTimeMs(), ::Pair),
    ) { tests, answered, testsDay, folders, (overall, time) ->
        ReportData(
            tests = tests.filter { it.total > 0 },
            answeredPerDay = answered.associate { it.day to it.count },
            testsPerDay = testsDay.associate { it.day to it.count },
            folders = folders,
            overall = overall,
            totalTimeMs = time,
            today = today,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

private enum class HeatMetric(val label: String, val unit: String, val thresholds: List<Int>) {
    QUESTIONS("Questions", "questions", listOf(10, 25, 50)),
    TESTS("Tests", "tests", listOf(2, 3, 4)),
}

@Composable
fun ReportsScreen(onOpenTest: (Long) -> Unit) {
    val vm = appViewModel { ReportsViewModel(it) }
    val data by vm.data.collectAsStateWithLifecycle()
    var selectedTest by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var metric by rememberSaveable { mutableStateOf(HeatMetric.QUESTIONS) }

    AppScaffold(title = "Reports", showExam = true) { padding ->
        val d = data ?: return@AppScaffold
        if (d.tests.isEmpty() && d.overall.total == 0) {
            EmptyState(
                "Your report card is empty",
                "It fills up as you practise and take tests: scores, progress over time, and accuracy by subject.",
                Modifier.padding(padding),
            )
            return@AppScaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { Tiles(d) }

            if (d.tests.isNotEmpty()) item {
                val shown = d.tests.takeLast(30)
                ChartCard("Score per test", subtitle = if (d.tests.size > 30) "Last 30 tests" else null) {
                    val sel = selectedTest?.takeIf { it in shown.indices }
                    val caption = if (sel != null) {
                        val t = shown[sel]
                        "${formatWhen(t.endedAt)} · ${t.title} · ${formatScore(t.score)}/${formatScore(t.maxScore)} (${pctText(t.scorePct)})"
                    } else {
                        "Tap a point for details · best ${pctText(shown.maxOf { it.scorePct })}, average ${pctText(shown.map { it.scorePct }.average().toFloat())}"
                    }
                    Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ScoreTrendChart(
                        values = shown.map { it.scorePct },
                        xLabels = shortDate(shown.first().endedAt).let { first ->
                            val last = shortDate(shown.last().endedAt)
                            // All on one day: label by test number instead of repeating the date.
                            if (first == last) "Test ${d.tests.size - shown.size + 1}" to "Test ${d.tests.size}" else first to last
                        },
                        selected = sel,
                        onSelect = { selectedTest = it },
                    )
                }
            }

            item {
                val counts = if (metric == HeatMetric.QUESTIONS) d.answeredPerDay else d.testsPerDay
                ChartCard("Activity", subtitle = "Last $WEEKS weeks") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeatMetric.entries.forEach { m ->
                            FilterChip(selected = metric == m, onClick = { metric = m }, label = { Text("${m.label} per day") })
                        }
                    }
                    val caption = selectedDay?.let { day ->
                        val q = d.answeredPerDay[day] ?: 0
                        val t = d.testsPerDay[day] ?: 0
                        "${LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("EEE d MMM"))}: $q questions answered, $t test${if (t == 1) "" else "s"}"
                    } ?: activitySummary(d, counts)
                    Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ActivityHeatmap(
                        counts = counts,
                        today = d.today,
                        thresholds = metric.thresholds,
                        selected = selectedDay,
                        onSelect = { selectedDay = it },
                        weeks = WEEKS,
                    )
                    HeatLegend(metric.thresholds, metric.unit)
                }
            }

            if (d.folders.isNotEmpty()) item {
                ChartCard("Accuracy by subject folder", subtitle = "Practice and tests · weakest first") {
                    AccuracyBars(
                        d.folders.sortedBy { it.correct.toFloat() / it.total }.map {
                            val acc = it.correct.toFloat() / it.total
                            Triple(it.name, acc, "${pctText(acc)} · ${it.correct}/${it.total}")
                        },
                    )
                }
            }

            if (d.tests.isNotEmpty()) {
                item { Text("Test history", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
                items(d.tests.reversed(), key = { it.id }) { t -> TestRow(t) { onOpenTest(t.id) } }
            }
        }
    }
}

@Composable
private fun Tiles(d: ReportData) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                StatTile("Tests taken", "${d.tests.size}", Modifier.weight(1f))
                StatTile(
                    "Average test score",
                    if (d.tests.isEmpty()) "–" else pctText(d.tests.map { it.scorePct }.average().toFloat()),
                    Modifier.weight(1f),
                )
            }
            Row {
                StatTile("Questions answered", "${d.overall.total}", Modifier.weight(1f))
                StatTile("Overall accuracy", d.overall.accuracy?.let { pctText(it) } ?: "–", Modifier.weight(1f))
            }
            Text(
                "Study time ${formatDuration(d.totalTimeMs)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun ChartCard(title: String, subtitle: String?, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            content()
        }
    }
}

@Composable
private fun TestRow(t: TestSummary, onClick: () -> Unit) {
    val colors = LocalAnswerColors.current
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t.title.ifEmpty { "Test" }, style = MaterialTheme.typography.titleSmall)
                Text(formatWhen(t.endedAt) + " · " + formatDuration(t.activeMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("✓ ${t.correct}", style = MaterialTheme.typography.labelMedium, color = colors.correct)
                    Text("✗ ${t.wrong}", style = MaterialTheme.typography.labelMedium, color = colors.wrong)
                    Text("– ${t.skipped}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(formatScore(t.score) + "/" + formatScore(t.maxScore), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(pctText(t.scorePct), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun pctText(f: Float): String = minus("${Math.round(f * 100)}%")

private fun shortDate(millis: Long): String =
    java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(millis))

/** "Active 12 of the last 126 days · current streak 3 days" (streak counts today or yesterday). */
private fun activitySummary(d: ReportData, counts: Map<Long, Int>): String {
    val days = WEEKS * 7
    val active = (0 until days).count { (counts[d.today - it] ?: 0) > 0 }
    var streak = 0
    var day = if ((counts[d.today] ?: 0) > 0) d.today else d.today - 1
    while ((counts[day] ?: 0) > 0) { streak++; day-- }
    return "Active $active of the last $days days" + if (streak > 0) " · current streak $streak day${if (streak == 1) "" else "s"}" else ""
}
