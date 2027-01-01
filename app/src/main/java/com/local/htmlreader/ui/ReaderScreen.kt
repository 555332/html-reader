package com.local.htmlreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.local.htmlreader.data.*
import com.local.htmlreader.web.ReaderScripts
import com.local.htmlreader.web.ReadingView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private enum class Panel { FIND, APPEARANCE, OUTLINE, FULLSCREEN }
private const val PAGED_TEXT_BYTES = 2 * 1024 * 1024

@Composable
fun ReaderScreen(
    doc: HtmlDocument, prefs: ReaderSettings, busy: Boolean, snackbar: SnackbarHostState,
    model: MainViewModel, immersive: (Boolean) -> Unit
) {
    if (doc.format == DocumentFormat.PDF) {
        PdfReaderScreen(doc, busy, snackbar, model, immersive)
    } else {
        WebReaderScreen(doc, prefs, busy, snackbar, model, immersive)
    }
}

private class SectionPreview(val index: Int, val html: ByteArray?, val error: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebReaderScreen(
    doc: HtmlDocument, prefs: ReaderSettings, busy: Boolean, snackbar: SnackbarHostState,
    model: MainViewModel, immersive: (Boolean) -> Unit
) {
    val paged = when (doc.format) {
        // HTML is one live document. Cutting it breaks styles, IDs and scripts at the end.
        DocumentFormat.HTML -> false
        DocumentFormat.TEXT, DocumentFormat.MARKDOWN -> doc.fileSizeBytes > PAGED_TEXT_BYTES
        DocumentFormat.EPUB, DocumentFormat.DOCX, DocumentFormat.XLSX, DocumentFormat.PPTX -> true
        else -> false
    }
    var revision by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(doc.position.page) }
    var sections by remember { mutableStateOf(emptyList<String>()) }
    var preview by remember { mutableStateOf<SectionPreview?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<ReadingView?>(null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    val progress = remember { mutableFloatStateOf(if (paged) doc.position.offset else doc.scrollProgress) }
    val fullscreen = panel == Panel.FULLSCREEN
    val finding = panel == Panel.FIND
    val sectionTitle = when (doc.format) {
        DocumentFormat.EPUB -> "章节"
        DocumentFormat.XLSX -> "工作表"
        DocumentFormat.PPTX -> "幻灯片"
        else -> "分页"
    }

    fun select(index: Int) {
        if (index in sections.indices && selected != index) {
            selected = index
            progress.floatValue = 0f
            preview = null
            model.updatePosition(doc.id, ReadingPosition(index, 0f, sections.size), leaving = false)
        }
    }

    if (paged) LaunchedEffect(revision) {
        preview = null
        openError = null
        try {
            withContext(Dispatchers.IO) {
                PreviewBook.open(File(model.libraryRoot, doc.sandboxRelPath), doc.format).use { book ->
                    require(book.sections.isNotEmpty()) { "文件中没有可预览的内容" }
                    withContext(Dispatchers.Main) {
                        if (sections.isEmpty() && doc.position.count == 1 && selected == 0 && book.sections.size > 1) {
                            val parts = doc.scrollProgress * book.sections.size
                            selected = parts.toInt().coerceIn(book.sections.indices)
                            progress.floatValue = (parts - selected).coerceIn(0f, 1f)
                        }
                        sections = book.sections
                        selected = selected.coerceIn(sections.indices)
                    }
                    snapshotFlow { selected }.collectLatest { index ->
                        val loaded = try {
                            SectionPreview(index, book.html(index).toByteArray(Charsets.UTF_8))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            SectionPreview(index, null, error.message ?: "无法读取此页")
                        }
                        withContext(Dispatchers.Main) { preview = loaded }
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            openError = error.message ?: "无法打开此文件"
        }
    }

    if (paged) DisposableEffect(Unit) {
        onDispose {
            if (sections.isNotEmpty()) {
                model.updatePosition(doc.id, ReadingPosition(selected, progress.floatValue, sections.size), leaving = true)
            }
        }
    }
    DisposableEffect(fullscreen) {
        if (fullscreen) immersive(true)
        onDispose { if (fullscreen) immersive(false) }
    }
    BackHandler {
        val view = page
        when {
            panel != null -> panel = null
            view != null && view.canGoBack() -> view.goBack()
            else -> model.closeReader()
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = if (fullscreen) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!fullscreen) {
                Column {
                    if (finding) FindBar(page) { panel = null }
                    else TopAppBar(
                        title = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium) },
                        navigationIcon = {
                            IconButton(model::closeReader) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回书架") }
                        },
                        actions = {
                            IconButton({ panel = Panel.FIND }, enabled = page != null) {
                                Icon(Icons.Default.Search, "页内查找")
                            }
                            if (doc.sourceUri != null) IconButton({
                                model.refresh(doc) {
                                    if (paged) {
                                        preview = null
                                        revision++
                                    } else page?.refresh()
                                }
                            }, enabled = !busy) {
                                Icon(Icons.Default.Refresh, "从原文件刷新")
                            }
                        }
                    )
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider()
                }
            }
        },
        bottomBar = {
            if (!fullscreen && !finding) {
                ReaderControls(
                    progress, { page?.seek(it) }, { panel = it },
                    if (paged) sectionTitle else null, selected, sections.size, ::select
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            val loaded = preview?.takeIf { it.index == selected }
            val error = openError ?: loaded?.error
            when {
                error != null -> Text(error, Modifier.align(Alignment.Center).padding(24.dp))
                paged && loaded == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> key(loaded?.index, revision) {
                    AndroidView(
                        factory = { context ->
                            ReadingView(context, model.libraryRoot, doc, prefs,
                                initialOffset = progress.floatValue,
                                html = loaded?.html,
                                report = { if (!paged || selected == loaded?.index) progress.floatValue = it },
                                persist = { value, leaving ->
                                    if (!paged) model.updateProgress(doc.id, value, leaving)
                                    else if (!leaving && selected == loaded?.index) {
                                        model.updatePosition(doc.id, ReadingPosition(selected, value, sections.size), leaving = false)
                                    }
                                }
                            ).also { page = it }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = {
                            if (page === it) page = null
                            it.release()
                        },
                        update = { it.appearance(prefs) }
                    )
                }
            }
            if (fullscreen) FilledTonalIconButton(
                { panel = null },
                Modifier.align(Alignment.BottomEnd).padding(16.dp)
            ) { Icon(ReaderIcons.collapse, "退出全屏") }
        }
    }

    when (panel) {
        Panel.APPEARANCE -> ModalBottomSheet(onDismissRequest = { panel = null }) {
            Appearance(prefs, model::setThemeMode, model::setTextZoom)
        }
        Panel.OUTLINE -> ModalBottomSheet(onDismissRequest = { panel = null }) {
            if (paged) SectionOutline(sectionTitle, sections, selected) {
                select(it)
                panel = null
            } else Outline(page) { panel = null }
        }
        else -> Unit
    }
}

@Composable
private fun ReaderControls(
    progress: FloatState, seek: (Float) -> Unit, show: (Panel) -> Unit,
    sectionTitle: String?, selected: Int, count: Int, select: (Int) -> Unit
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val ratio = drag ?: progress.floatValue
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
        HorizontalDivider()
        if (sectionTitle != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ select(selected - 1) }, enabled = selected > 0 && count > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一页")
                }
                TextButton({ show(Panel.OUTLINE) }, Modifier.weight(1f), enabled = count > 0) {
                    Text(if (count > 0) "$sectionTitle  ${selected + 1} / $count" else sectionTitle)
                }
                IconButton({ select(selected + 1) }, enabled = selected + 1 < count) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一页")
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sectionTitle == null) IconButton({ show(Panel.OUTLINE) }) {
                Icon(Icons.AutoMirrored.Filled.List, "目录")
            }
            Slider(ratio, { drag = it }, Modifier.weight(1f),
                onValueChangeFinished = { drag?.let(seek); drag = null })
            Text("${(ratio * 100).toInt()}%", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 4.dp))
            IconButton({ show(Panel.APPEARANCE) }) { Icon(ReaderIcons.type, "阅读外观") }
            IconButton({ show(Panel.FULLSCREEN) }) { Icon(ReaderIcons.expand, "沉浸阅读") }
        }
    }
}

@Composable
private fun SectionOutline(title: String, sections: List<String>, selected: Int, select: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
        LazyColumn(Modifier.heightIn(max = 460.dp), state = rememberLazyListState(selected)) {
            itemsIndexed(sections) { index, label ->
                Text(
                    label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (index == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().clickable { select(index) }.padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun FindBar(page: ReadingView?, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var count by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    DisposableEffect(page) {
        page?.setFindListener { active, total, done ->
            if (done) count = if (total == 0) "0" else "${active + 1}/$total"
        }
        onDispose {
            page?.setFindListener(null)
            page?.clearMatches()
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(page, query) {
        count = ""
        if (query.isBlank()) page?.clearMatches() else {
            delay(220)
            page?.findAllAsync(query)
        }
    }
    Row(Modifier.statusBarsPadding().displayCutoutPadding().fillMaxWidth().padding(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus),
            singleLine = true, placeholder = { Text("查找") },
            suffix = { if (query.isNotBlank()) Text(count, style = MaterialTheme.typography.labelSmall) })
        IconButton({ page?.findNext(false) }) { Icon(Icons.Default.KeyboardArrowUp, "上一处") }
        IconButton({ page?.findNext(true) }) { Icon(Icons.Default.KeyboardArrowDown, "下一处") }
        IconButton(close) { Icon(Icons.Default.Close, "关闭查找") }
    }
}

@Composable
private fun Appearance(prefs: ReaderSettings, theme: (ReaderThemeMode) -> Unit, zoom: (Int) -> Unit) {
    var value by remember(prefs.textZoom) { mutableFloatStateOf(prefs.textZoom.toFloat()) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("阅读外观", style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderThemeMode.entries.forEach { mode ->
                FilterChip(prefs.themeMode == mode, { theme(mode) }, label = { Text(mode.label) },
                    modifier = Modifier.weight(1f), shape = CircleShape)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("字号  ${value.roundToInt()}%", Modifier.weight(1f))
            TextButton({ value = 100f; zoom(100) }) { Text("重置") }
        }
        Slider(value, { value = it }, valueRange = 75f..200f, steps = 24,
            onValueChangeFinished = { zoom(value.roundToInt()) })
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Outline(page: ReadingView?, close: () -> Unit) {
    var items by remember { mutableStateOf<List<TocItem>?>(null) }
    LaunchedEffect(page) { page?.outline { items = it } }
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
        Text("目录", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
        val entries = items
        when {
            entries == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            entries.isEmpty() -> Text("这篇文档没有章节标题", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(entries) { item ->
                    Text(
                        item.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = if (item.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().clickable {
                            item.elementId.toIntOrNull()?.let { page?.evaluateJavascript(ReaderScripts.heading(it), null) }
                            close()
                        }.padding(start = (item.level.coerceIn(1, 6) * 12 - 12).dp, top = 12.dp, bottom = 12.dp)
                    )
                }
            }
        }
    }
}
