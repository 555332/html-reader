package com.local.htmlreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReadingPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private data class PdfSearchRequest(val term: String, val start: Int, val sequence: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PdfReaderScreen(
    doc: HtmlDocument, busy: Boolean, snackbar: SnackbarHostState,
    model: MainViewModel, immersive: (Boolean) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val file = remember(doc.sandboxRelPath) { File(model.libraryRoot, doc.sandboxRelPath) }
    var revision by remember { mutableIntStateOf(0) }
    var pdf by remember { mutableStateOf<PdfDocument?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var position by remember { mutableStateOf(doc.position.normalized()) }
    val page by remember { derivedStateOf { position.page } }
    val count = pdf?.pageCount ?: 0
    val zoom by remember { derivedStateOf { position.zoom } }
    var viewport by remember { mutableStateOf<PdfViewport?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    var jumping by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf<PdfSearchRequest?>(null) }
    var searchSequence by remember { mutableIntStateOf(0) }
    var lastMatch by remember { mutableStateOf<Int?>(null) }
    var searchStatus by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }

    fun savePosition(leaving: Boolean) {
        if (pdf != null) model.updatePosition(doc.id, position, leaving)
    }

    fun select(index: Int) {
        viewport?.jumpTo(index)
    }

    fun cancelSearch() {
        search = null
        searching = false
        searchStatus = null
        lastMatch = null
    }

    fun startSearch() {
        if (query.isNotBlank() && count > 0 && !searching) {
            val start = lastMatch?.let { (it + 1) % count } ?: page
            search = PdfSearchRequest(query, start, ++searchSequence)
            searching = true
            searchStatus = "正在查找文字…"
        }
    }

    LaunchedEffect(revision) {
        try {
            withContext(Dispatchers.IO) {
                PdfDocument(file).use { opened ->
                    require(opened.pageCount > 0) { "此 PDF 没有页面" }
                    withContext(Dispatchers.Main) {
                        position = position.copy(
                            page = position.page.coerceIn(0, opened.pageCount - 1),
                            count = opened.pageCount,
                            zoom = position.zoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
                        )
                        pdf = opened
                    }
                    awaitCancellation()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SecurityException) {
            openError = "此 PDF 需要密码或限制了预览"
        } catch (_: Exception) {
            openError = "无法打开此 PDF，请检查文件是否完整"
        }
    }
    LaunchedEffect(search) {
        val request = search ?: return@LaunchedEffect
        try {
            val index = withContext(Dispatchers.IO) { findPdfPage(context, file, request.term, request.start) }
            val previous = lastMatch
            lastMatch = index
            if (index != null) {
                select(index)
                searchStatus = if (index == previous) "仅第 ${index + 1} 页有匹配文字" else "第 ${index + 1} 页含有匹配文字"
            } else {
                searchStatus = "未找到可搜索的匹配文字"
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            searchStatus = "无法提取此 PDF 的文字"
        } finally {
            if (search == request) searching = false
        }
    }
    LaunchedEffect(doc.id) {
        snapshotFlow { if (pdf != null) position else null }.collectLatest { current ->
            delay(250)
            if (current != null) model.updatePosition(doc.id, current, leaving = false)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { savePosition(leaving = false) }
    DisposableEffect(Unit) {
        onDispose { savePosition(leaving = true) }
    }
    DisposableEffect(fullscreen) {
        if (fullscreen) immersive(true)
        onDispose { if (fullscreen) immersive(false) }
    }
    BackHandler {
        when {
            fullscreen -> fullscreen = false
            finding -> {
                finding = false
                cancelSearch()
            }
            else -> model.closeReader()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = if (fullscreen) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!fullscreen) Column {
                if (finding) PdfFindBar(
                    query, { query = it; cancelSearch() }, searchStatus, lastMatch != null, searching,
                    submit = ::startSearch,
                    close = { finding = false; cancelSearch() }
                ) else TopAppBar(
                    title = {
                        Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium)
                    },
                    navigationIcon = {
                        IconButton(model::closeReader) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回书架") }
                    },
                    actions = {
                        IconButton({ finding = true }, enabled = pdf != null) {
                            Icon(Icons.Default.Search, "查找 PDF 文字")
                        }
                        if (doc.sourceUri != null) IconButton({
                            model.refresh(doc) {
                                pdf = null
                                openError = null
                                revision++
                            }
                        }, enabled = !busy) { Icon(Icons.Default.Refresh, "从原文件刷新") }
                    }
                )
                if (busy || searching) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider()
            }
        },
        bottomBar = {
            if (!fullscreen && !finding && pdf != null) PdfControls(
                page, count, zoom,
                jump = { jumping = true },
                resize = { viewport?.setZoom(it) },
                fullscreen = { fullscreen = true; finding = false; cancelSearch() }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            val document = pdf
            val error = openError
            when {
                error != null -> Text(error, Modifier.align(Alignment.Center).padding(24.dp))
                document == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> key(document) {
                    val background = MaterialTheme.colorScheme.surfaceVariant.toArgb()
                    AndroidView(
                        factory = { viewContext ->
                            PdfViewport(viewContext, document, position) { position = it }.also { viewport = it }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { if (viewport === it) viewport = null },
                        update = { it.setBackgroundColor(background) }
                    )
                }
            }
            if (fullscreen) FilledTonalIconButton(
                { fullscreen = false }, Modifier.align(Alignment.BottomEnd).padding(16.dp)
            ) { Icon(ReaderIcons.collapse, "退出全屏") }
        }
    }
    if (jumping) PdfJumpDialog(page, count, close = { jumping = false }) {
        select(it)
        jumping = false
    }
}

@Composable
private fun PdfControls(
    page: Int, count: Int, zoom: Float, jump: () -> Unit,
    resize: (Float) -> Unit, fullscreen: () -> Unit
) {
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(jump, Modifier.weight(1f)) { Text("第 ${page + 1} / $count 页") }
            IconButton({ resize(zoom - .25f) }, Modifier.semantics { contentDescription = "缩小" }, enabled = zoom > PDF_MIN_ZOOM) {
                Text("−", style = MaterialTheme.typography.titleLarge)
            }
            TextButton({ resize(PDF_MIN_ZOOM) }, Modifier.semantics { contentDescription = "适合宽度" }) {
                Text("${(zoom * 100).roundToInt()}%")
            }
            IconButton({ resize(zoom + .25f) }, Modifier.semantics { contentDescription = "放大" }, enabled = zoom < PDF_MAX_ZOOM) {
                Text("+", style = MaterialTheme.typography.titleLarge)
            }
            IconButton(fullscreen) { Icon(ReaderIcons.expand, "沉浸阅读") }
        }
    }
}

@Composable
private fun PdfFindBar(
    query: String, setQuery: (String) -> Unit, status: String?, found: Boolean, searching: Boolean,
    submit: () -> Unit, close: () -> Unit
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val search = {
        keyboard?.hide()
        submit()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.statusBarsPadding().displayCutoutPadding().fillMaxWidth().padding(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                query, setQuery, Modifier.weight(1f).focusRequester(focus),
                singleLine = true, placeholder = { Text("查找文字") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() })
            )
            IconButton(search, enabled = query.isNotBlank() && !searching) {
                if (found) Icon(Icons.Default.KeyboardArrowDown, "查找下一页")
                else Icon(Icons.Default.Search, "查找")
            }
            IconButton(close) { Icon(Icons.Default.Close, "关闭查找") }
        }
        status?.let { Text(it, Modifier.padding(start = 12.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun PdfJumpDialog(current: Int, count: Int, close: () -> Unit, select: (Int) -> Unit) {
    var input by remember { mutableStateOf("") }
    val page = input.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("跳转到页") },
        text = {
            OutlinedTextField(
                input, { input = it.take(10) }, singleLine = true,
                label = { Text("页码") }, placeholder = { Text("${current + 1}") },
                supportingText = { Text("1 至 $count") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { page?.let { select(it - 1) } })
            )
        },
        confirmButton = { TextButton({ page?.let { select(it - 1) } }, enabled = page != null) { Text("跳转") } },
        dismissButton = { TextButton(close) { Text("取消") } }
    )
}
