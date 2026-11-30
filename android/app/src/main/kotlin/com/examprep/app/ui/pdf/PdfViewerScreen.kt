package com.examprep.app.ui.pdf

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.examprep.app.data.ExamRepository
import com.examprep.app.pdf.PdfPages
import com.examprep.app.ui.common.AppScaffold
import com.examprep.app.ui.common.EmptyState
import com.examprep.app.ui.common.ZoomDialog
import com.examprep.app.ui.common.ZoomableBitmap
import com.examprep.app.ui.common.appViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PdfViewerViewModel(private val repo: ExamRepository, docId: Long) : ViewModel() {
    val doc = repo.document(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    sealed interface State {
        data object Loading : State
        data class Ready(val pages: Int) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state
    private var pdf: PdfPages? = null

    /** A few rendered pages kept for scrolling back (each is several MB). */
    private val cache = LruCache<String, Bitmap>(6)

    init {
        viewModelScope.launch {
            val d = doc.filterNotNull().first()
            _state.value = try {
                val p = withContext(Dispatchers.IO) { PdfPages.open(repo.pdfFile(d)) }
                pdf = p
                State.Ready(p.pageCount)
            } catch (e: Throwable) {
                State.Error("Can't open this PDF (${e.javaClass.simpleName}). It may be protected or damaged.")
            }
        }
    }

    suspend fun page(index: Int, widthPx: Int): Bitmap? {
        val key = "$index@$widthPx"
        cache.get(key)?.let { return it }
        val bmp = runCatching { pdf?.renderPage(index, widthPx) }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    suspend fun aspect(index: Int): Float? = runCatching { pdf?.pageSize(index)?.let { (w, h) -> w.toFloat() / h } }.getOrNull()

    override fun onCleared() {
        pdf?.close()
        pdf = null
    }
}

/** Reads an imported PDF page by page. Tap a page to zoom; the counter at the top jumps to a page. */
@Composable
fun PdfViewerScreen(docId: Long, initialPage: Int, onBack: () -> Unit) {
    val vm = appViewModel { PdfViewerViewModel(it, docId) }
    val doc by vm.doc.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (initialPage - 1).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    var goTo by rememberSaveable { mutableStateOf(false) }
    var zoomed by rememberSaveable { mutableStateOf<Int?>(null) }
    val pages = (state as? PdfViewerViewModel.State.Ready)?.pages ?: 0

    AppScaffold(
        title = doc?.displayName?.removeSuffix(".pdf") ?: "PDF",
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = {
            if (pages > 0) TextButton(onClick = { goTo = true }) { Text("${list.firstVisibleItemIndex + 1} / $pages") }
        },
    ) { padding ->
        when (val s = state) {
            PdfViewerViewModel.State.Loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is PdfViewerViewModel.State.Error -> EmptyState("Can't show this PDF", s.message, Modifier.padding(padding))
            is PdfViewerViewModel.State.Ready -> BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val widthPx = with(LocalDensity.current) { (maxWidth - 16.dp).roundToPx() }.coerceIn(320, 1440)
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentPadding = PaddingValues(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(s.pages, key = { it }) { i -> PageView(vm, i, widthPx, onClick = { zoomed = i }) }
                }
            }
        }
    }

    if (goTo && pages > 0) {
        var text by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { goTo = false },
            title = { Text("Go to page") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    label = { Text("1 – $pages") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    text.toIntOrNull()?.let { p -> scope.launch { list.scrollToItem((p - 1).coerceIn(0, pages - 1)) } }
                    goTo = false
                }) { Text("Go") }
            },
            dismissButton = { TextButton(onClick = { goTo = false }) { Text("Cancel") } },
        )
    }

    zoomed?.let { i ->
        ZoomDialog(onDismiss = { zoomed = null }) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val px = with(LocalDensity.current) { maxWidth.roundToPx() * 2 }.coerceAtMost(2400)
                val big by produceState<ImageBitmap?>(null, i) { value = vm.page(i, px)?.asImageBitmap() }
                big?.let { ZoomableBitmap(it) } ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun PageView(vm: PdfViewerViewModel, index: Int, widthPx: Int, onClick: () -> Unit) {
    val aspect by produceState(0.7071f, index) { vm.aspect(index)?.let { value = it } }
    val bitmap by produceState<ImageBitmap?>(null, index, widthPx) { value = vm.page(index, widthPx)?.asImageBitmap() }
    Box(
        Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.White).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        if (b == null) CircularProgressIndicator(Modifier.size(28.dp))
        else Image(b, contentDescription = "Page ${index + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}
