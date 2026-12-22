package com.local.htmlreader.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReaderSettings
import com.local.htmlreader.data.ReaderThemeMode
import com.local.htmlreader.data.TocItem
import com.local.htmlreader.web.ReaderScripts
import kotlinx.serialization.json.Json
import java.io.File

class ReaderJsBridge(
    private val onProgressCallback: (Float) -> Unit,
    private val onTocCallback: (List<TocItem>) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true }

    @JavascriptInterface
    fun onProgress(ratio: Float) {
        onProgressCallback(ratio)
    }

    @JavascriptInterface
    fun onTocExtracted(tocJson: String) {
        val parsed = runCatching { json.decodeFromString<List<TocItem>>(tocJson) }
            .getOrDefault(emptyList())
        onTocCallback(parsed)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderScreen(
    document: HtmlDocument,
    libraryRoot: File,
    readerSettings: ReaderSettings,
    tocItems: List<TocItem>,
    statusMessage: String?,
    onClearStatus: () -> Unit,
    onBack: () -> Unit,
    onProgressChanged: (Float) -> Unit,
    onTocExtracted: (List<TocItem>) -> Unit,
    onThemeModeChange: (ReaderThemeMode) -> Unit,
    onTextZoomChange: (Int) -> Unit,
    onRefreshFromSource: (onRefreshed: () -> Unit) -> Unit,
    onImmersiveChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isImmersive by remember { mutableStateOf(false) }
    var showAppearanceSheet by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var reloadNonce by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    val latestThemeMode by rememberUpdatedState(readerSettings.themeMode)
    val latestProgress by rememberUpdatedState(document.scrollProgress)

    val virtualUrl = remember(document.sandboxRelPath) {
        "https://appassets.androidplatform.net/library/${document.sandboxRelPath}"
    }

    // Android 17 预测性返回：先退查找/全屏/网页历史，再返回书架
    BackHandler {
        val wv = webViewRef
        when {
            showFindBar -> {
                showFindBar = false
                findQuery = ""
                wv?.clearMatches()
            }
            isImmersive -> {
                isImmersive = false
                onImmersiveChanged(false)
            }
            wv != null && wv.canGoBack() -> {
                wv.goBack()
            }
            else -> onBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onImmersiveChanged(false)
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface("ReaderBridge")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    LaunchedEffect(statusMessage) {
        if (!statusMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(statusMessage)
            onClearStatus()
        }
    }

    LaunchedEffect(readerSettings.themeMode, readerSettings.textZoom, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.settings.textZoom = readerSettings.textZoom
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(
                wv.settings,
                readerSettings.themeMode == ReaderThemeMode.DARK
            )
        }
        wv.evaluateJavascript(ReaderScripts.themeScript(readerSettings.themeMode), null)
    }

    val assetLoader = remember(libraryRoot) {
        WebViewAssetLoader.Builder()
            .addPathHandler(
                "/library/",
                WebViewAssetLoader.InternalStoragePathHandler(context, libraryRoot)
            )
            .build()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!isImmersive) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回书架")
                        }
                    },
                    title = {
                        Text(
                            text = document.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        IconButton(onClick = { showFindBar = !showFindBar }) {
                            Icon(Icons.Default.Search, contentDescription = "页内搜索")
                        }
                        if (document.sourceUri != null) {
                            IconButton(
                                onClick = {
                                    onRefreshFromSource {
                                        reloadNonce++
                                        webViewRef?.loadUrl(virtualUrl)
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "从原文件同步刷新")
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (!isImmersive) {
                BottomAppBar {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { showTocSheet = true }) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "目录")
                        }
                        IconButton(onClick = { showAppearanceSheet = true }) {
                            Icon(Icons.Default.FormatSize, contentDescription = "外观与字号")
                        }
                        IconButton(
                            onClick = {
                                isImmersive = true
                                onImmersiveChanged(true)
                            }
                        ) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "沉浸全屏")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (showFindBar && !isImmersive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { q ->
                                findQuery = q
                                if (q.isBlank()) {
                                    webViewRef?.clearMatches()
                                } else {
                                    webViewRef?.findAllAsync(q)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("在当前页面中查找...") },
                            singleLine = true
                        )
                        IconButton(onClick = { webViewRef?.findNext(false) }) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上一个")
                        }
                        IconButton(onClick = { webViewRef?.findNext(true) }) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下一个")
                        }
                        IconButton(
                            onClick = {
                                showFindBar = false
                                findQuery = ""
                                webViewRef?.clearMatches()
                            }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "关闭查找")
                        }
                    }
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            val initialZoom = readerSettings.textZoom
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                allowFileAccess = false
                                allowContentAccess = false
                                cacheMode = WebSettings.LOAD_DEFAULT
                                textZoom = initialZoom
                            }

                            addJavascriptInterface(
                                ReaderJsBridge(
                                    onProgressCallback = onProgressChanged,
                                    onTocCallback = onTocExtracted
                                ),
                                "ReaderBridge"
                            )

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest
                                ): WebResourceResponse? {
                                    return assetLoader.shouldInterceptRequest(request.url)
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest
                                ): Boolean {
                                    val target = request.url ?: return false
                                    val targetBase = target.toString().substringBefore('#')
                                    val currentBase = view?.url?.substringBefore('#')
                                    val fragment = target.fragment
                                    // 同文档 #锚点跳转：直接平滑滚动到对应元素，不重载页面
                                    if (!fragment.isNullOrEmpty() && (targetBase == currentBase || targetBase == virtualUrl)) {
                                        view?.evaluateJavascript(
                                            ReaderScripts.scrollToElementScript(fragment),
                                            null
                                        )
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    view?.evaluateJavascript(
                                        ReaderScripts.bootstrapScript(latestProgress),
                                        null
                                    )
                                    view?.evaluateJavascript(
                                        ReaderScripts.themeScript(latestThemeMode),
                                        null
                                    )
                                }
                            }

                            loadUrl(virtualUrl)
                            webViewRef = this
                        }
                    },
                    update = { wv ->
                        val currentBase = wv.url?.substringBefore('#')
                        if (currentBase != virtualUrl && reloadNonce >= 0) {
                            wv.loadUrl(virtualUrl)
                        }
                    }
                )
            }

            if (isImmersive) {
                IconButton(
                    onClick = {
                        isImmersive = false
                        onImmersiveChanged(false)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FullscreenExit,
                        contentDescription = "退出全屏",
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
                    )
                }
            }
        }
    }

    if (showAppearanceSheet) {
        ModalBottomSheet(onDismissRequest = { showAppearanceSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("阅读外观", style = MaterialTheme.typography.titleMedium)

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReaderThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = readerSettings.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }

                Column {
                    Text(
                        text = "字号缩放：${readerSettings.textZoom}%",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = readerSettings.textZoom.toFloat(),
                        onValueChange = { onTextZoomChange(it.toInt()) },
                        valueRange = 75f..200f,
                        steps = 24
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showTocSheet) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text("文档目录", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(12.dp))
                if (tocItems.isEmpty()) {
                    Text(
                        text = "当前 HTML 未检测到 h1–h4 标题标签。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 28.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp)
                    ) {
                        items(tocItems, key = { it.elementId }) { item ->
                            val indent = ((item.level - 1).coerceAtLeast(0) * 16).dp
                            Text(
                                text = item.text,
                                style = if (item.level <= 2) {
                                    MaterialTheme.typography.bodyLarge
                                } else {
                                    MaterialTheme.typography.bodyMedium
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showTocSheet = false
                                        webViewRef?.evaluateJavascript(
                                            ReaderScripts.scrollToElementScript(item.elementId),
                                            null
                                        )
                                    }
                                    .padding(start = indent, top = 10.dp, bottom = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
