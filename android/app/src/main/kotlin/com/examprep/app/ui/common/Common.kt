package com.examprep.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.examprep.app.container
import com.examprep.app.data.ExamRepository
import com.examprep.app.ui.theme.LocalAnswerColors
import com.examprep.parser.TextReflow

/** ViewModel scoped to the current screen, built with the app's repository. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(crossinline create: (ExamRepository) -> VM): VM {
    val repo = LocalContext.current.container.repository
    return viewModel { create(repo) }
}

/**
 * Screen frame: top bar + content. Insets: the top bar handles the status bar, and the app's
 * navigation bar/rail handles the bottom, so the content itself gets no extra window insets.
 */
/** Opens the Exams screen (provided by the navigation host). */
val LocalOpenExams = staticCompositionLocalOf<() -> Unit> { {} }

/** Whole days from today until [examDay] (UTC-midnight ms of a calendar date), or null. */
fun daysLeft(examDay: Long?): Long? =
    examDay?.let { it / 86_400_000L - java.time.LocalDate.now().toEpochDay() }

/** The active exam, shown in every main tab's top bar; tap to see and switch exams. */
@Composable
fun ExamChip() {
    val repo = LocalContext.current.container.repository
    val exam by repo.activeExam.collectAsStateWithLifecycle()
    val open = LocalOpenExams.current
    val e = exam ?: return
    val days = daysLeft(e.examDate)?.takeIf { it >= 0 }
    AssistChip(
        onClick = open,
        label = { Text(e.name + (days?.let { " · ${it}d" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, "Switch exam", Modifier.size(18.dp)) },
        modifier = Modifier.padding(end = 8.dp).widthIn(max = 170.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
    title: String,
    navigationIcon: @Composable () -> Unit = {},
    showExam: Boolean = false,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    snackbarHostState: SnackbarHostState? = null,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = navigationIcon,
                actions = { if (showExam) ExamChip(); actions() },
            )
        },
        floatingActionButton = floatingActionButton,
        snackbarHost = { snackbarHostState?.let { SnackbarHost(it) } },
        bottomBar = bottomBar,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        content = content,
    )
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 420.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Question stem + options.
 * [reveal] = show right/wrong colours (practice, results). Otherwise the chosen option is highlighted (tests).
 */
@Composable
fun QuestionBlock(
    label: String,
    stem: String,
    options: List<String>,
    chosen: Int?,
    answerIndex: Int?,
    reveal: Boolean,
    onChoose: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
    images: List<String> = emptyList(),
    optionImages: List<String> = emptyList(),
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        if (stem.isNotEmpty()) Text(stem, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        QuestionImages(images)
        Spacer(Modifier.height(4.dp))
        options.forEachIndexed { i, text ->
            OptionCard(
                letter = ('A' + i).toString(),
                text = text,
                image = optionImages.getOrNull(i)?.takeIf { it.isNotEmpty() },
                state = when {
                    reveal && i == answerIndex -> OptionState.CORRECT
                    reveal && i == chosen -> OptionState.WRONG
                    !reveal && i == chosen -> OptionState.SELECTED
                    else -> OptionState.NORMAL
                },
                onClick = onChoose?.let { { it(i) } },
            )
        }
    }
}

enum class OptionState { NORMAL, SELECTED, CORRECT, WRONG }

@Composable
private fun OptionCard(letter: String, text: String, image: String?, state: OptionState, onClick: (() -> Unit)?) {
    val answer = LocalAnswerColors.current
    val scheme = MaterialTheme.colorScheme
    val (container, content, accent) = when (state) {
        OptionState.NORMAL -> Triple(scheme.surfaceContainerLow, scheme.onSurface, scheme.outline)
        OptionState.SELECTED -> Triple(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary)
        OptionState.CORRECT -> Triple(answer.correctContainer, answer.onCorrectContainer, answer.correct)
        OptionState.WRONG -> Triple(answer.wrongContainer, answer.onWrongContainer, answer.wrong)
    }
    val colors = CardDefaults.cardColors(containerColor = container, contentColor = content)
    val border = BorderStroke(if (state == OptionState.NORMAL) 1.dp else 2.dp, accent)
    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(30.dp).background(if (state == OptionState.NORMAL) Color.Transparent else accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    letter,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (state == OptionState.NORMAL) scheme.onSurfaceVariant else scheme.surface,
                )
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // An option that is a picture ("A. [graph]") shows the picture.
                image?.let { QuestionImages(listOf(it)) }
                if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val shape = RoundedCornerShape(12.dp)
    if (onClick != null) {
        Card(onClick = onClick, shape = shape, colors = colors, border = border) { body() }
    } else {
        Card(shape = shape, colors = colors, border = border) { body() }
    }
}

/** Explanation sections from the PDF: final answer and quick recall first, the long parts collapsible. */
@Composable
fun ExplanationBlock(sections: Map<String, String>, modifier: Modifier = Modifier, images: List<String> = emptyList()) {
    if (sections.isEmpty() && images.isNotEmpty()) {
        QuestionImages(images, modifier)
        return
    }
    if (sections.isEmpty()) {
        Text(
            "No explanation in the source PDF.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    val shortFirst = listOf("final answer", "quick recall")
    val long = sections.keys.filter { it !in shortFirst }
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            shortFirst.forEach { key -> sections[key]?.let { SectionText(key, it) } }
            QuestionImages(images)
            long.forEach { key ->
                var open by rememberSaveable(key) { mutableStateOf(false) }
                HorizontalDivider()
                TextButton(onClick = { open = !open }, contentPadding = PaddingValues(0.dp)) {
                    Text((if (open) "▾ " else "▸ ") + key.replaceFirstChar { it.uppercase() })
                }
                if (open) Text(TextReflow.reflow(sections.getValue(key)), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SectionText(key: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            key.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(TextReflow.reflow(text), style = MaterialTheme.typography.bodyMedium)
    }
}

fun flagLabel(flag: String): String = when {
    flag == "no_answer" -> "No answer found"
    flag == "answer_out_of_range" -> "Answer letter doesn't match the options"
    flag == "duplicate_options" -> "Two options are identical"
    flag == "empty_stem" -> "Question text missing"
    flag == "mentions_image" -> "Refers to a picture, but none was found in the PDF"
    flag == "answer_unmatched" -> "The PDF's answer doesn't match any option"
    flag == "answer_conflict" -> "The answer letter and the answer text disagree"
    flag == "empty_option" -> "An option is empty"
    flag == "user_flagged" -> "You flagged this question"
    flag.startsWith("option_count_") -> "${flag.removePrefix("option_count_")} options found"
    else -> flag
}

/** "1 h 05 min", "12 min 30 s", "45 s". */
fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s >= 3600 -> "%d h %02d min".format(s / 3600, (s % 3600) / 60)
        s >= 60 -> "%d min %02d s".format(s / 60, s % 60)
        else -> "$s s"
    }
}

/** "Today 3:35 PM", "Yesterday 9:10 AM", "2 Dec 3:35 PM", "2 Dec 2025" (other years). */
fun formatWhen(millis: Long): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(then.time)
    val sameYear = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)
    val dayDiff = now.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "Today $time"
        sameYear && dayDiff == 1 -> "Yesterday $time"
        sameYear -> java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(then.time) + " $time"
        else -> java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(then.time)
    }
}

/** Countdown clock: "1:05:09" or "04:59". */
fun formatClock(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

@Composable
fun rememberSnackbarHost(): SnackbarHostState = remember { SnackbarHostState() }
