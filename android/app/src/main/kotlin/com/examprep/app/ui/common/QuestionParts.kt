package com.examprep.app.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.examprep.app.container
import com.examprep.app.data.QuestionDetail
import com.examprep.app.data.QuestionEntity
import com.examprep.app.pdf.PdfPages
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Navigation for question actions, provided by the navigation host. */
class QuestionNav(val edit: (questionId: Long) -> Unit, val openPdf: (docId: Long, page: Int) -> Unit)

val LocalQuestionNav = staticCompositionLocalOf { QuestionNav({}, { _, _ -> }) }

// ======================= pictures =======================

/** Decodes a picture no wider than [maxWidthPx] (memory matters on 4 GB phones). */
fun decodeSampled(file: File, maxWidthPx: Int): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxWidthPx) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** The question's pictures, full width; tap one to zoom. */
@Composable
fun QuestionImages(paths: List<String>, modifier: Modifier = Modifier) {
    if (paths.isEmpty()) return
    val repo = LocalContext.current.container.repository
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        paths.forEach { PictureView(repo.imageFile(it)) }
    }
}

@Composable
private fun PictureView(file: File) {
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeSampled(file, widthPx)?.asImageBitmap() }
    }
    var zoom by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val b = bitmap
    if (b == null) {
        Box(
            Modifier.fillMaxWidth().height(120.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (file.isFile) CircularProgressIndicator(Modifier.size(24.dp))
            else Text("Picture missing", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    Image(
        b,
        contentDescription = "Picture from the question. Tap to zoom.",
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(shape).background(Color.White)
            .clickable { zoom = true },
    )
    if (zoom) ZoomDialog(onDismiss = { zoom = false }) {
        val big by produceState<ImageBitmap?>(null, file) {
            value = withContext(Dispatchers.IO) { decodeSampled(file, widthPx * 2)?.asImageBitmap() }
        }
        ZoomableBitmap(big ?: b)
    }
}

/** Full-screen black viewer with a close button. */
@Composable
fun ZoomDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            content()
            FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                Icon(Icons.Filled.Close, "Close")
            }
        }
    }
}

/** Pinch to zoom (1–6×), drag to pan, double-tap to zoom in or reset. */
@Composable
fun ZoomableBitmap(bitmap: ImageBitmap, modifier: Modifier = Modifier) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1) / 2
        val maxY = size.height * (s - 1) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    Box(
        modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val s = (scale * zoom).coerceIn(1f, 6f)
                    offset = clamp(offset + pan, s)
                    scale = s
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                })
            },
    ) {
        Image(
            bitmap,
            contentDescription = "Zoomed picture",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
    }
}

// ======================= the original, as printed =======================

private data class SnippetPart(val page: Int, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

/** The page regions a question covers, from its first line to its answer (at most 3 pages). */
private fun snippetParts(q: QuestionEntity): List<SnippetPart> {
    val column = q.x1 - q.x0 < 0.75f // its column on a two-column page
    val x0 = if (column) (q.x0 - 0.02f).coerceAtLeast(0f) else 0.02f
    val x1 = if (column) (q.x1 + 0.02f).coerceAtMost(1f) else 0.98f
    // Read by an older version (no position saved): the whole page.
    if (q.endPage < q.page || q.endPage == 0) return listOf(SnippetPart(q.page, 0f, 0.03f, 1f, 0.97f))
    return (q.page..minOf(q.endPage, q.page + 2)).mapNotNull { p ->
        val y0 = if (p == q.page) (q.y - 0.012f).coerceAtLeast(0f) else 0.04f
        val y1 = if (p == q.endPage) (q.endY + 0.004f).coerceAtMost(1f) else 0.96f
        if (y1 - y0 < 0.01f) null else SnippetPart(p, x0, y0, x1, y1)
    }
}

/**
 * The question exactly as printed in its PDF (question, options, answer), to check what was read.
 * Tap it to open that page.
 */
@Composable
fun PdfSnippet(q: QuestionEntity, modifier: Modifier = Modifier) {
    val repo = LocalContext.current.container.repository
    val nav = LocalQuestionNav.current
    val widthPx = with(LocalDensity.current) { (LocalConfiguration.current.screenWidthDp.dp - 32.dp).roundToPx() }.coerceIn(320, 1400)
    val parts by produceState<List<ImageBitmap>?>(null, q.id, q.page, q.endPage, q.y, q.endY) {
        val file = repo.pdfFileFor(q.documentId)
        value = if (file == null) emptyList() else snippetParts(q).mapNotNull { p ->
            PdfPages.region(file, p.page, p.x0, p.y0, p.x1, p.y1, widthPx)?.asImageBitmap()
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "As printed in the PDF · page ${q.page} (tap to open)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        when (val ps = parts) {
            null -> Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            else -> if (ps.isEmpty()) {
                Text("The PDF file isn't available.", style = MaterialTheme.typography.bodySmall)
            } else ps.forEach { b ->
                Image(
                    b,
                    contentDescription = "The question as printed in the PDF",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                        .background(Color.White)
                        .clickable { nav.openPdf(q.documentId, q.page) },
                )
            }
        }
    }
}

// ======================= subject / topic =======================

/**
 * Where a question is filed ("ENT · Larynx"), with its actions: change subject or topic, correct
 * it, see it in the PDF, flag it for review. Shows live data, so a change appears at once.
 */
@Composable
fun QuestionPlaceRow(questionId: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val repo = context.container.repository
    val detail by remember(questionId) { repo.questionDetail(questionId) }.collectAsStateWithLifecycle(null)
    val d = detail ?: return
    val nav = LocalQuestionNav.current
    val scope = rememberCoroutineScope()
    var refiling by rememberSaveable { mutableStateOf(false) }
    var original by rememberSaveable(questionId) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AssistChip(
            onClick = { refiling = true },
            label = {
                Text(d.placeFolderName + (d.question.topic?.let { " · $it" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            trailingIcon = { Icon(Icons.Filled.Edit, "Change subject or topic", Modifier.size(16.dp)) },
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.weight(1f))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Question options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Change subject or topic") }, onClick = { menu = false; refiling = true })
                DropdownMenuItem(
                    text = { Text(if (original) "Hide the original" else "Show original in PDF") },
                    onClick = { menu = false; original = !original },
                )
                DropdownMenuItem(text = { Text("Correct this question") }, onClick = { menu = false; nav.edit(questionId) })
                DropdownMenuItem(
                    text = { Text("See in PDF (page ${d.question.page})") },
                    onClick = { menu = false; nav.openPdf(d.question.documentId, d.question.page) },
                )
                DropdownMenuItem(
                    text = { Text("Flag for review") },
                    onClick = {
                        menu = false
                        scope.launch {
                            repo.flagForReview(questionId)
                            Toast.makeText(context, "Moved to review in \"${d.docName}\"; it's out of practice until you accept it.", Toast.LENGTH_LONG).show()
                        }
                    },
                )
            }
        }
    }
    if (original) PdfSnippet(d.question, Modifier.padding(top = 4.dp))
    }
    if (refiling) RefileDialog(d, onDismiss = { refiling = false })
}

/**
 * Move a question to another subject folder (or a new one) and set its topic (an existing one or
 * a new one). The PDF's own subject/topic is offered as a suggestion.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RefileDialog(d: QuestionDetail, onDismiss: () -> Unit) {
    val repo = LocalContext.current.container.repository
    val scope = rememberCoroutineScope()
    val folders by remember { repo.examFolders() }.collectAsStateWithLifecycle(emptyList())
    val topics by remember { repo.topics() }.collectAsStateWithLifecycle(emptyList())
    var folderId by rememberSaveable { mutableStateOf(d.placeFolderId) }
    var newFolder by rememberSaveable { mutableStateOf("") }
    var topic by rememberSaveable { mutableStateOf(d.question.topic ?: "") }
    val pdfSubject = d.question.meta["subject"]?.takeIf { s -> folders.none { it.name.equals(s, ignoreCase = true) && it.id == folderId } }
    val pdfTopic = d.question.meta["topic"]?.takeIf { !it.equals(topic, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Subject and topic") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Subject folder", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (pdfSubject != null) {
                    SuggestionChip(
                        onClick = {
                            val existing = folders.firstOrNull { it.name.equals(pdfSubject, ignoreCase = true) }
                            if (existing != null) { folderId = existing.id; newFolder = "" } else newFolder = pdfSubject
                        },
                        label = { Text("PDF says: $pdfSubject") },
                    )
                }
                folders.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = newFolder.isBlank() && f.id == folderId, role = Role.RadioButton) {
                            folderId = f.id; newFolder = ""
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = newFolder.isBlank() && f.id == folderId, onClick = null)
                        Text(f.name + if (f.id == d.docFolderId) "  (its PDF's folder)" else "", Modifier.padding(start = 8.dp))
                    }
                }
                OutlinedTextField(
                    value = newFolder,
                    onValueChange = { newFolder = it },
                    singleLine = true,
                    label = { Text("…or a new folder") },
                    modifier = Modifier.fillMaxWidth(),
                )
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text("Topic", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = topic,
                    onValueChange = { topic = it },
                    singleLine = true,
                    label = { Text("e.g. Larynx (empty = none)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                val suggestions = (listOfNotNull(pdfTopic) + topics)
                    .filter { it.contains(topic.trim(), ignoreCase = true) && !it.equals(topic.trim(), ignoreCase = true) }
                    .distinct().take(8)
                if (suggestions.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        suggestions.forEach { s -> SuggestionChip(onClick = { topic = s }, label = { Text(s) }) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    val target = if (newFolder.isNotBlank()) repo.folderNamed(newFolder) else folderId
                    repo.refile(d.question.id, target, topic)
                    onDismiss()
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
