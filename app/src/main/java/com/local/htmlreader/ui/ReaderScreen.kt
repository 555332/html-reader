package com.local.htmlreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class Panel { FIND, APPEARANCE, OUTLINE, FULLSCREEN }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    doc: HtmlDocument, prefs: ReaderSettings, busy: Boolean, snackbar: SnackbarHostState,
    model: MainViewModel, immersive: (Boolean) -> Unit
) {
    var page by remember { mutableStateOf<ReadingView?>(null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    val progress = remember { mutableFloatStateOf(doc.scrollProgress) }
    val fullscreen = panel == Panel.FULLSCREEN
    val finding = panel == Panel.FIND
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
                            IconButton({ panel = Panel.FIND }) { Icon(Icons.Default.Search, "页内查找") }
                            if (doc.sourceUri != null) IconButton({ model.refresh(doc) { page?.refresh() } }, enabled = !busy) {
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
                ReaderControls(progress, { page?.seek(it) }, { panel = it })
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            AndroidView(
                factory = { context ->
                    ReadingView(context, model.libraryRoot, doc, prefs,
                        report = { progress.floatValue = it },
                        persist = { value, leaving -> model.updateProgress(doc.id, value, leaving) }
                    ).also { page = it }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.release() },
                update = { it.appearance(prefs) }
            )
            if (fullscreen) FilledTonalIconButton(
                { panel = null },
                Modifier.align(Alignment.BottomEnd).padding(16.dp)
            ) { Icon(Icons.Default.FullscreenExit, "退出全屏") }
        }
    }

    when (panel) {
        Panel.APPEARANCE -> ModalBottomSheet(onDismissRequest = { panel = null }) {
            Appearance(prefs, model::setThemeMode, model::setTextZoom)
        }
        Panel.OUTLINE -> ModalBottomSheet(onDismissRequest = { panel = null }) {
            Outline(page) { panel = null }
        }
        else -> Unit
    }
}

@Composable
private fun ReaderControls(progress: FloatState, seek: (Float) -> Unit, show: (Panel) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val ratio = drag ?: progress.floatValue
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ show(Panel.OUTLINE) }) { Icon(Icons.AutoMirrored.Filled.List, "目录") }
            Slider(ratio, { drag = it }, Modifier.weight(1f),
                onValueChangeFinished = { drag?.let(seek); drag = null })
            Text("${(ratio * 100).toInt()}%", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 4.dp))
            IconButton({ show(Panel.APPEARANCE) }) { Icon(Icons.Default.FormatSize, "阅读外观") }
            IconButton({ show(Panel.FULLSCREEN) }) { Icon(Icons.Default.Fullscreen, "沉浸阅读") }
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
