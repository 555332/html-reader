package com.local.htmlreader.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.local.htmlreader.R
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReaderSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class ShelfOrder(val label: String) { RECENT("最近阅读"), ADDED("最近导入"), TITLE("按标题") }
private val dateFormat = DateTimeFormatter.ofPattern("MM月dd日")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    documents: List<HtmlDocument>, settings: ReaderSettings, busy: Boolean, snackbar: SnackbarHostState,
    onOpen: (String) -> Unit, onImport: () -> Unit, onBind: () -> Unit, onSync: () -> Unit,
    onRestore: () -> Unit,
    onPin: (String) -> Unit, onDelete: (String) -> Unit, onResume: (Boolean) -> Unit, onKeepOn: (Boolean) -> Unit
) {
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf(ShelfOrder.RECENT) }
    var settingsOpen by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<HtmlDocument?>(null) }
    val grid = rememberLazyGridState()
    val recent = remember(documents, settings.lastOpenedDocId) {
        documents.find { it.id == settings.lastOpenedDocId }
    }
    val visible = remember(documents, query, order) {
        val q = query.trim()
        val matches = if (q.isEmpty()) documents else documents.filter {
            it.title.contains(q, true) || it.fileName.contains(q, true)
        }
        val pinned = compareByDescending<HtmlDocument> { it.isPinned }
        when (order) {
            ShelfOrder.RECENT -> matches
            ShelfOrder.ADDED -> matches.sortedWith(pinned.thenByDescending { it.addedAt })
            ShelfOrder.TITLE -> matches.sortedWith(pinned.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        }
    }
    fun closeSearch() { search = false; query = "" }
    BackHandler(search) { closeSearch() }
    LaunchedEffect(documents.isEmpty()) { if (documents.isEmpty()) closeSearch() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        if (search) {
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(Unit) { focus.requestFocus() }
                            TextField(
                                query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus),
                                placeholder = { Text("搜索标题或文件名") }, singleLine = true,
                                trailingIcon = {
                                    if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Close, "清空") }
                                }
                            )
                        } else Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.ic_launcher_foreground), null,
                                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.graphics.Color(0xFF20594C)),
                                contentScale = ContentScale.Crop)
                            Text("静阅", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.headlineSmall)
                        }
                    },
                    navigationIcon = {
                        if (search) IconButton(::closeSearch) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "结束搜索") }
                    },
                    actions = {
                        if (!search) {
                            if (documents.isNotEmpty()) IconButton({ search = true }) { Icon(Icons.Default.Search, "搜索书架") }
                            if (settings.boundFolderUri != null) IconButton(onSync, enabled = !busy) {
                                Icon(Icons.Default.Refresh, "同步文件夹")
                            }
                            IconButton({ settingsOpen = true }) { Icon(Icons.Default.Settings, "书架设置") }
                        }
                    }
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        floatingActionButton = {
            if (documents.isNotEmpty() && !search && !busy) {
                val expanded by remember { derivedStateOf { grid.firstVisibleItemIndex == 0 } }
                ExtendedFloatingActionButton(
                    onClick = onImport, expanded = expanded,
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Default.Add, "导入文件") }, text = { Text("导入") }
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            when {
                documents.isEmpty() -> EmptyLibrary(busy, onImport, onBind)
                visible.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("没有找到匹配的文档", style = MaterialTheme.typography.titleMedium)
                    TextButton({ query = "" }) { Text("清空搜索") }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(336.dp), state = grid,
                    modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 104.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    if (recent != null && !search) item("continue", span = { GridItemSpan(maxLineSpan) }) {
                        ContinueReading(recent) { onOpen(recent.id) }
                    }
                    item("order", span = { GridItemSpan(maxLineSpan) }) {
                        ShelfHeading(search, visible.size, order) { order = it }
                    }
                    items(visible, key = { it.id }) { doc ->
                        DocumentRow(doc, { onOpen(doc.id) }, { onPin(doc.id) }, { removing = doc })
                    }
                }
            }
        }
    }

    if (settingsOpen) ModalBottomSheet(onDismissRequest = { settingsOpen = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            Text("书架设置", style = MaterialTheme.typography.titleLarge)
            TextButton({ settingsOpen = false; onRestore() }, enabled = !busy) { Text("恢复旧版书架") }
            TextButton({ settingsOpen = false; onBind() }, enabled = !busy) {
                Icon(ReaderIcons.folder, null)
                Text(if (settings.boundFolderUri == null) "绑定文件夹" else "更换绑定文件夹", Modifier.padding(start = 8.dp))
            }
            HorizontalDivider()
            SwitchRow("启动时继续上次阅读", settings.autoResumeLast, onResume)
            SwitchRow("阅读时保持屏幕常亮", settings.keepScreenOn, onKeepOn)
            Text("支持 HTML、TXT、Markdown、PDF、EPUB、DOCX、XLSX、PPTX，可一次导入多个文件。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
        }
    }

    removing?.let { doc ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("移出书架？") },
            text = { Text("将移除《${doc.title}》的本地副本和阅读进度。原文件会保留。") },
            confirmButton = { TextButton({ onDelete(doc.id); removing = null }) {
                Text("移除", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton({ removing = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun SwitchRow(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, change)
    }
}

@Composable
private fun EmptyLibrary(busy: Boolean, onImport: () -> Unit, onBind: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Lake(Modifier.widthIn(max = 316.dp).fillMaxWidth().aspectRatio(1.6f))
        Spacer(Modifier.height(22.dp))
        Text("从第一篇开始", style = MaterialTheme.typography.headlineSmall)
        Text("HTML · TXT · Markdown · PDF · EPUB\nDOCX · XLSX · PPTX", Modifier.padding(top = 10.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onImport, Modifier.padding(top = 30.dp).heightIn(min = 50.dp).widthIn(min = 188.dp), enabled = !busy) {
            Icon(Icons.Default.Add, null)
            Text("导入文件", Modifier.padding(start = 8.dp))
        }
        TextButton(onBind, Modifier.padding(top = 4.dp), enabled = !busy) {
            Icon(ReaderIcons.folder, null, Modifier.size(19.dp))
            Text("绑定文件夹", Modifier.padding(start = 8.dp))
        }
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun ContinueReading(doc: HtmlDocument, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = open).padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1.45f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("继续阅读", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.padding(start = 6.dp).size(16.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
            Text(doc.title, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(progress = { doc.scrollProgress }, modifier = Modifier.weight(1f),
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = .16f))
                Text(doc.percent, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
        Lake(Modifier.weight(1f).height(122.dp))
    }
}

@Composable
private fun ShelfHeading(search: Boolean, count: Int, current: ShelfOrder, change: (ShelfOrder) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (search) "搜索结果" else "我的书架", style = MaterialTheme.typography.titleMedium)
        Text("$count", Modifier.weight(1f).padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            TextButton({ expanded = true }) {
                Text(current.label)
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
            }
            DropdownMenu(expanded, { expanded = false }) {
                ShelfOrder.entries.forEach { order ->
                    DropdownMenuItem(text = { Text(order.label) }, onClick = { change(order); expanded = false },
                        trailingIcon = { if (current == order) Icon(Icons.Default.Check, null) })
                }
            }
        }
    }
}

private val HtmlDocument.percent get() = "${(scrollProgress * 100).toInt()}%"

@Composable
private fun DocumentRow(doc: HtmlDocument, open: () -> Unit, pin: () -> Unit, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val meta = remember(doc) {
        val date = Instant.ofEpochMilli(doc.lastOpenedAt.takeIf { it > 0 } ?: doc.addedAt)
            .atZone(ZoneId.systemDefault()).format(dateFormat)
        val state = if (doc.lastOpenedAt == 0L && doc.scrollProgress == 0f) "未读" else "已读 ${doc.percent}"
        "$state  ·  ${Formatter.formatShortFileSize(context, doc.fileSizeBytes)}  ·  $date"
    }
    Column {
        Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BookSpine(doc.format)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (doc.isPinned) Icon(ReaderIcons.pin, "已置顶", Modifier.padding(end = 4.dp).size(15.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Text(doc.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                }
                Text(meta, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "管理 ${doc.fileName}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(if (doc.isPinned) "取消置顶" else "置顶") },
                        leadingIcon = { Icon(ReaderIcons.pin, null) }, onClick = { menu = false; pin() })
                    DropdownMenuItem(text = { Text("移出书架") }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menu = false; remove() })
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 60.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(.6f))
    }
}
