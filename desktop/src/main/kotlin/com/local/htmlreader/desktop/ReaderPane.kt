package com.local.htmlreader.desktop

import com.local.htmlreader.data.DocumentFormat
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.PreviewBook
import com.local.htmlreader.data.ReadingPosition
import javafx.animation.KeyFrame
import javafx.animation.Timeline
import javafx.application.Platform
import javafx.collections.FXCollections
import javafx.concurrent.Worker
import javafx.event.EventDispatcher
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.ProgressIndicator
import javafx.scene.control.TextField
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.input.MouseEvent
import javafx.scene.input.ScrollEvent
import javafx.scene.layout.BorderPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import javafx.scene.web.WebView
import javafx.stage.Stage
import javafx.util.Duration
import javafx.util.StringConverter
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

internal class ReaderPane(
    private val document: HtmlDocument,
    private val file: File,
    private val io: ExecutorService,
    private val window: Stage,
    private val goBack: () -> Unit,
    private val save: (ReadingPosition) -> Unit
) : BorderPane() {
    private val isPdf = document.format == DocumentFormat.PDF
    private val web = if (isPdf) null else WebView().apply { isContextMenuEnabled = false }
    private val originalUrl = if (document.format == DocumentFormat.HTML) OfflineHtml.attach(document.id, file) else null
    private var pdfOffset = 0.0
    private val pdfView = if (isPdf) ContinuousPdfView(io, ::onPdfPositionChanged) else null
    private val viewport = StackPane(checkNotNull(pdfView ?: web))
    private val exitFullScreen = styledButton("退出全屏   Esc", "exit-fullscreen") {
        window.isFullScreen = false
    }.apply {
        isVisible = false
        isFocusTraversable = false
        StackPane.setAlignment(this, Pos.TOP_CENTER)
        StackPane.setMargin(this, Insets(8.0))
    }
    private val spinner = ProgressIndicator().apply { maxWidth = 33.0; maxHeight = 33.0 }
    private val notice = Label().apply { styleClass.add("notice"); isWrapText = true }
    private val pageInput = TextField().apply {
        prefColumnCount = 4
        accessibleText = "跳转到页码"
        setOnAction {
            val target = (text.toIntOrNull() ?: (page + 1)) - 1
            pdfView?.requestFocus()
            goToPage(target)
            text = (page + 1).toString()
        }
        focusedProperty().addListener { _, _, focused -> if (!focused) text = (page + 1).toString() }
    }
    private val pageTotal = Label().apply { styleClass.add("muted") }
    private val sections = ComboBox<Int>().apply {
        prefWidth = 230.0
        accessibleText = "目录"
        visibleRowCount = 16
    }
    private val previous = styledButton("上一${document.format.sectionUnit}", "quiet") { goToPage(page - 1) }
    private val next = styledButton("下一${document.format.sectionUnit}", "quiet") { goToPage(page + 1) }
    private val zoomReset = styledButton("100%", "quiet") { changeZoom(1.0) }.apply { accessibleText = "重置缩放" }
    private val zoomOut = styledButton("−", "quiet") { changeZoom(zoom / ZOOM_STEP) }.apply { accessibleText = "缩小" }
    private val zoomIn = styledButton("+", "quiet") { changeZoom(zoom * ZOOM_STEP) }.apply { accessibleText = "放大" }
    private val search = TextField().apply {
        promptText = if (isPdf) "搜索全文" else "搜索当前内容"
        accessibleText = promptText
        prefColumnCount = 19
        setOnAction { find(forward = true) }
    }
    private val searchStatus = Label().apply { styleClass.add("muted"); isWrapText = true }
    private val previousMatch = styledButton("上一处", "quiet") { find(forward = false) }
    private val nextMatch = styledButton("下一处", "quiet") { find(forward = true) }
    private val closeSearch = styledButton("关闭搜索", "quiet") { hideSearch() }
    private val searchRow = HBox(7.0, search, previousMatch, nextMatch, searchStatus, spacer(), closeSearch).apply {
        styleClass.add("search-row")
        alignment = Pos.CENTER_LEFT
        isVisible = false
        isManaged = false
    }
    private val status = Label().apply { styleClass.add("muted") }
    private val searchIo = Executors.newSingleThreadExecutor { Thread(it, "静阅 PDF 搜索").apply { isDaemon = true } }
    private val searchRequest = AtomicInteger()
    private val persistTimer = Timeline(KeyFrame(Duration.seconds(1.0), { persist() })).apply {
        cycleCount = Timeline.INDEFINITE
    }
    private var openPdf: PdfBook? = null
    private var openBook: PreviewBook? = null
    private var page = 0
    private var pageCount = 0
    private var zoom = document.position.zoom.toDouble().takeIf(Double::isFinite)?.coerceIn(MIN_ZOOM, MAX_ZOOM) ?: 1.0
    private val request = AtomicInteger()
    private var ready = false
    private var closed = false
    private var updatingSections = false
    private var lastSaved: ReadingPosition = document.position
    private var pdfMatchPage: Int? = null
    private var pdfQuery = ""
    private var pendingWebOffset: Double? = null

    init {
        styleClass.add("reader")
        val title = Label(document.title).apply {
            styleClass.add("reader-title")
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val bar = HBox(15.0, styledButton("返回书库", "quiet", goBack), title,
            Label(document.format.label).apply { styleClass.add("format-badge") },
            styledButton("查找", "quiet") { showSearch() },
            styledButton("全屏  F11", "quiet") { toggleFullScreen() }).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("topbar")
            visibleProperty().bind(window.fullScreenProperty().not())
            managedProperty().bind(visibleProperty())
        }
        top = VBox(bar, searchRow)
        center = viewport
        val navigation = HBox(7.0, previous, next, if (isPdf) HBox(5.0, pageInput, pageTotal).apply {
            alignment = Pos.CENTER_LEFT
        } else sections).apply { alignment = Pos.CENTER_LEFT }
        bottom = HBox(8.0, navigation, spacer(), status, zoomOut, zoomReset, zoomIn).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("reader-footer")
            managedProperty().bind(visibleProperty())
        }
        pageInput.focusedProperty().addListener { _, _, focused ->
            if (!focused && window.isFullScreen) bottom.isVisible = false
        }
        viewport.children.addAll(spinner, notice, exitFullScreen)
        addEventFilter(MouseEvent.MOUSE_MOVED) { event ->
            if (window.isFullScreen) {
                val nearCenter = kotlin.math.abs(event.sceneX - width / 2) < 90
                val edge = if (exitFullScreen.isVisible) 60.0 else 6.0
                exitFullScreen.isVisible = nearCenter && event.sceneY < edge && !searchRow.isVisible
            }
        }
        setOnMouseExited { exitFullScreen.isVisible = false }
        StackPane.setAlignment(notice, Pos.TOP_CENTER)
        StackPane.setMargin(notice, Insets(20.0))
        notice.isVisible = false
        spinner.isMouseTransparent = true
        // Scale the native event once, before WebKit picks the scrollable element
        // under the pointer. This also keeps PDF scrolling and nested sidebars in sync.
        val dispatch = viewport.eventDispatcher
        viewport.eventDispatcher = EventDispatcher { event, tail ->
            val adjusted = if (event is ScrollEvent && event.eventType == ScrollEvent.SCROLL &&
                event.deltaY != 0.0 && !event.isDirect && !event.isInertia && event.touchCount == 0 &&
                !event.isShortcutDown && !event.isShiftDown && !event.isAltDown && !event.isMetaDown
            ) {
                ScrollEvent(
                    event.source, event.target, ScrollEvent.SCROLL,
                    event.sceneX, event.sceneY, event.screenX, event.screenY,
                    event.isShiftDown, event.isControlDown, event.isAltDown, event.isMetaDown,
                    event.isDirect, event.isInertia, event.deltaX, event.deltaY * WHEEL_SPEED,
                    event.totalDeltaX, event.totalDeltaY * WHEEL_SPEED,
                    event.textDeltaXUnits, event.textDeltaX, event.textDeltaYUnits,
                    event.textDeltaY * WHEEL_SPEED, event.touchCount, event.pickResult
                )
            } else event
            dispatch.dispatchEvent(adjusted, tail)
        }
        addEventFilter(ScrollEvent.SCROLL) { event ->
            if (!isPdf && event.isShortcutDown && event.deltaY != 0.0) {
                changeZoom(if (event.deltaY > 0) zoom * ZOOM_STEP else zoom / ZOOM_STEP)
                event.consume()
            }
        }
        search.textProperty().addListener { _, _, _ ->
            searchRequest.incrementAndGet()
            pdfMatchPage = null
            pdfQuery = ""
            searchStatus.text = ""
            previousMatch.isDisable = false
            nextMatch.isDisable = false
            web?.engine?.let { runCatching { it.executeScript("window.__jingyueSearch = undefined") } }
        }
        sections.valueProperty().addListener { _, _, index -> if (!updatingSections && index != null) goToPage(index) }
        setupWeb()
        updateChrome()
        open()
        persistTimer.play()
    }

    private fun onPdfPositionChanged(index: Int, offset: Double, scale: Double) {
        pdfOffset = offset
        if (page != index || zoom != scale) {
            page = index
            zoom = scale
            updateChrome()
        }
    }

    private fun setupWeb() {
        web?.engine?.let { engine ->
            if (originalUrl != null) {
                engine.userDataDirectory = File(file.parentFile, "web")
                engine.locationProperty().addListener { _, _, target ->
                    if (!closed && !target.isNullOrEmpty() && target.substringBefore('#') != originalUrl) {
                        engine.loadWorker.cancel()
                        showNotice("离线阅读仅支持文档内链接")
                    }
                }
            }
            engine.createPopupHandler = javafx.util.Callback { null }
            engine.loadWorker.stateProperty().addListener { _, _, state ->
                val offset = pendingWebOffset ?: return@addListener
                if (state == Worker.State.SUCCEEDED) {
                    pendingWebOffset = null
                    if (originalUrl != null) runCatching { engine.executeScript(OFFLINE_PAGE) }
                    runCatching {
                        engine.executeScript("""
                            (function(){
                              const root = document.scrollingElement || document.documentElement;
                              root.scrollTop = Math.max(0, root.scrollHeight - root.clientHeight) * $offset;
                            })()
                        """.trimIndent())
                    }
                    finished()
                } else if (state == Worker.State.FAILED) {
                    pendingWebOffset = null
                    failed(engine.loadWorker.exception)
                }
            }
        }
    }

    private fun open() {
        busy(true)
        if (originalUrl != null) {
            pageCount = 1
            val browser = checkNotNull(web)
            browser.zoom = zoom
            // Older releases stored byte chunks. Their aggregate ratio is the best
            // available position once the original document is rendered as a whole.
            pendingWebOffset = document.scrollProgress.toDouble().coerceIn(0.0, 1.0)
            browser.engine.load(originalUrl)
            return
        }
        io.submit {
            var pageSizes = emptyList<PdfPageSize>()
            val result = runCatching {
                if (isPdf) {
                    val pdf = PdfBook(file).also { openPdf = it }
                    pageSizes = pdf.pageSizes()
                    pdf.pageCount to emptyList<String>()
                } else {
                    val names = PreviewBook.open(file, document.format).also { openBook = it }.sections
                    names.size to names
                }
            }
            Platform.runLater {
                if (closed) return@runLater
                result.fold({ (count, titles) ->
                    if (count <= 0) {
                        failed(IllegalArgumentException("文档没有可阅读的内容"))
                        return@fold
                    }
                    pageCount = count
                    val index = document.position.page.coerceIn(0, count - 1)
                    val offset = document.position.offset.toDouble().coerceIn(0.0, 1.0)
                    if (isPdf) {
                        checkNotNull(pdfView).open(checkNotNull(openPdf), pageSizes, index, offset, zoom)
                        finished()
                    } else {
                        fillSections(titles)
                        display(index, offset)
                    }
                }, ::failed)
            }
        }
    }

    private fun fillSections(titles: List<String>) {
        sections.converter = object : StringConverter<Int>() {
            override fun toString(index: Int?): String = index?.let {
                titles[it].ifBlank { "第 ${it + 1} ${document.format.sectionUnit}" }
            }.orEmpty()

            override fun fromString(text: String?): Int? = null
        }
        sections.items = FXCollections.observableArrayList(titles.indices.toList())
    }

    private fun goToPage(index: Int) {
        val target = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (pageCount != 0 && page != target) {
            persist()
            if (isPdf) pdfView?.goTo(target) else display(target, 0.0)
        } else updateChrome()
    }

    private fun display(index: Int, offset: Double) {
        page = index
        ready = false
        notice.isVisible = false
        val ticket = request.incrementAndGet()
        pendingWebOffset = null
        updateChrome()
        busy(true)
        io.submit {
            if (ticket != request.get()) return@submit
            val result = runCatching { requireNotNull(openBook).html(index) }
            publish(ticket, result) { html ->
                val browser = requireNotNull(web)
                browser.zoom = zoom
                pendingWebOffset = offset
                browser.engine.loadContent(html)
            }
        }
    }

    private fun <T> publish(ticket: Int, result: Result<T>, success: (T) -> Unit) {
        Platform.runLater { if (!closed && ticket == request.get()) result.fold(success, ::failed) }
    }

    private fun finished() {
        ready = true
        busy(false)
        updateChrome()
        persist()
    }

    private fun failed(error: Throwable?) {
        ready = false
        busy(false)
        updateChrome()
        showNotice("无法显示文档：${error?.message ?: "读取失败"}")
    }

    fun showNotice(message: String) {
        notice.text = message
        notice.isVisible = true
    }

    private fun busy(value: Boolean) {
        spinner.isVisible = value
        status.text = when {
            value -> "正在加载…"
            isPdf -> "双击或 Ctrl + 滚轮缩放"
            else -> ""
        }
    }

    private fun updateChrome() {
        val hasPages = pageCount > 0
        previous.isDisable = page == 0
        next.isDisable = page >= pageCount - 1
        zoomOut.isDisable = !hasPages || zoom <= MIN_ZOOM
        zoomIn.isDisable = !hasPages || zoom >= MAX_ZOOM
        zoomReset.isDisable = !hasPages
        zoomReset.text = "${(zoom * 100).roundToInt()}%"
        pageInput.isDisable = !hasPages
        if (!pageInput.isFocused) pageInput.text = if (hasPages) (page + 1).toString() else ""
        pageTotal.text = if (hasPages) "/ $pageCount" else ""
        sections.isVisible = pageCount > 1
        sections.isManaged = sections.isVisible
        previous.isVisible = isPdf || pageCount > 1
        previous.isManaged = previous.isVisible
        next.isVisible = previous.isVisible
        next.isManaged = next.isVisible
        if (!isPdf && pageCount > 1) {
            updatingSections = true
            sections.value = page
            updatingSections = false
        }
    }

    private fun changeZoom(requested: Double) {
        if (!ready) return
        val newZoom = requested.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (newZoom == zoom) return
        if (isPdf) {
            pdfView?.setZoom(newZoom)
        } else {
            val offset = readOffset()
            zoom = newZoom
            val browser = requireNotNull(web)
            browser.zoom = zoom
            updateChrome()
            Platform.runLater {
                if (!closed && ready) {
                    runCatching {
                        browser.engine.executeScript("""
                            (function(){ const root = document.scrollingElement || document.documentElement;
                              root.scrollTop = Math.max(0, root.scrollHeight - root.clientHeight) * $offset; })()
                        """.trimIndent())
                    }
                    persist()
                }
            }
        }
    }

    private fun readOffset(): Double {
        if (isPdf) return pdfOffset.coerceIn(0.0, 1.0)
        val value = runCatching {
            web?.engine?.executeScript("""
                (function(){
                  const root = document.scrollingElement || document.documentElement;
                  const length = root.scrollHeight - root.clientHeight;
                  return length > 0 ? root.scrollTop / length : 0;
                })()
            """.trimIndent()) as? Number
        }.getOrNull()?.toDouble() ?: 0.0
        return value.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    }

    private fun persist() {
        if (!ready || closed) return
        val position = ReadingPosition(page, readOffset().toFloat(), pageCount, zoom.toFloat())
        if (position != lastSaved) {
            lastSaved = position
            save(position)
        }
    }

    private fun toggleFullScreen() {
        if (searchRow.isVisible) hideSearch()
        window.isFullScreen = !window.isFullScreen
    }

    fun fullScreenChanged(active: Boolean) {
        exitFullScreen.isVisible = false
        bottom.isVisible = !active
        if (!searchRow.isVisible) viewport.children.first().requestFocus()
    }

    private fun showSearch() {
        exitFullScreen.isVisible = false
        searchRow.isManaged = true
        searchRow.isVisible = true
        focusText(search)
    }

    private fun hideSearch() {
        searchRequest.incrementAndGet()
        searchRow.isManaged = false
        searchRow.isVisible = false
        previousMatch.isDisable = false
        nextMatch.isDisable = false
        viewport.children.first().requestFocus()
    }

    private fun find(forward: Boolean) {
        if (pageCount <= 0) return
        val query = search.text.trim()
        if (query.isEmpty()) return
        if (isPdf) findPdf(query, forward) else findWeb(query, forward)
    }

    private fun findPdf(query: String, forward: Boolean) {
        val ticket = searchRequest.incrementAndGet()
        val count = pageCount
        val prior = pdfMatchPage.takeIf { pdfQuery == query }
        val direction = if (forward) 1 else -1
        val start = (prior ?: page) + if (prior == null) 0 else direction
        searchStatus.text = "正在查找…"
        previousMatch.isDisable = true
        nextMatch.isDisable = true
        searchIo.submit {
            if (ticket != searchRequest.get()) return@submit
            val result = runCatching {
                var match: Pair<Int, String>? = null
                PdfBook(file).use { book ->
                    for (step in 0 until count) {
                        if (ticket != searchRequest.get()) break
                        val index = Math.floorMod(start + step * direction, count)
                        val excerpt = book.find(index, query) ?: continue
                        match = index to excerpt
                        break
                    }
                }
                match
            }
            Platform.runLater {
                if (closed || ticket != searchRequest.get()) return@runLater
                previousMatch.isDisable = false
                nextMatch.isDisable = false
                searchStatus.text = result.fold({ match ->
                    if (match == null) "未找到可搜索文字" else {
                        val (index, excerpt) = match
                        pdfMatchPage = index
                        pdfQuery = query
                        goToPage(index)
                        "第 ${index + 1} 页 · $excerpt"
                    }
                }, { "无法搜索此 PDF" })
            }
        }
    }

    private fun findWeb(query: String, forward: Boolean) {
        if (!ready) return
        val quoted = JsonPrimitive(query).toString()
        val result = runCatching {
            web?.engine?.executeScript("""
                (function(query, direction){
                  const needle = query.toLowerCase();
                  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
                  const matches = [];
                  for (let node = walker.nextNode(); node && matches.length < 10000; node = walker.nextNode()) {
                    if (node.parentNode.closest('style, script, [hidden]')) continue;
                    const value = node.nodeValue.toLowerCase();
                    for (let start = value.indexOf(needle); start >= 0 && matches.length < 10000;
                         start = value.indexOf(needle, start + needle.length)) {
                      matches.push([node, start]);
                    }
                  }
                  if (!matches.length) return '';
                  const prior = window.__jingyueSearch;
                  const index = prior && prior.query === query
                    ? (prior.index + direction + matches.length) % matches.length : (direction > 0 ? 0 : matches.length - 1);
                  window.__jingyueSearch = { query: query, index: index };
                  const match = matches[index];
                  const range = document.createRange();
                  range.setStart(match[0], match[1]);
                  range.setEnd(match[0], Math.min(match[0].length, match[1] + query.length));
                  const selection = window.getSelection();
                  selection.removeAllRanges();
                  selection.addRange(range);
                  window.scrollBy(0, range.getBoundingClientRect().top - window.innerHeight / 3);
                  return (index + 1) + ' / ' + matches.length;
                })($quoted, ${if (forward) 1 else -1})
            """.trimIndent())?.toString().orEmpty()
        }.getOrDefault("")
        searchStatus.text = result.ifBlank { "未找到匹配文字" }
    }

    fun handleKey(event: KeyEvent): Boolean {
        when {
            event.code == KeyCode.F11 -> toggleFullScreen()
            event.isShortcutDown && event.code == KeyCode.F -> showSearch()
            event.isShortcutDown && event.code == KeyCode.L -> goBack()
            event.isShortcutDown && event.code in listOf(KeyCode.PLUS, KeyCode.EQUALS, KeyCode.ADD) -> changeZoom(zoom * ZOOM_STEP)
            event.isShortcutDown && event.code in listOf(KeyCode.MINUS, KeyCode.SUBTRACT) -> changeZoom(zoom / ZOOM_STEP)
            event.isShortcutDown && event.code == KeyCode.DIGIT0 -> changeZoom(1.0)
            event.isShortcutDown && event.code == KeyCode.G && isPdf && ready -> {
                bottom.isVisible = true
                focusText(pageInput)
            }
            event.code == KeyCode.ESCAPE && searchRow.isVisible -> hideSearch()
            event.code == KeyCode.ESCAPE && window.isFullScreen && pageInput.isFocused -> pdfView?.requestFocus()
            event.code == KeyCode.ESCAPE && window.isFullScreen -> window.isFullScreen = false
            scene?.focusOwner is TextField || scene?.focusOwner is ComboBox<*> -> return false
            originalUrl != null -> return false
            event.code == KeyCode.LEFT -> goToPage(page - 1)
            event.code == KeyCode.RIGHT -> goToPage(page + 1)
            else -> return false
        }
        return true
    }

    fun close() {
        if (closed) return
        persist()
        closed = true
        request.incrementAndGet()
        persistTimer.stop()
        pdfView?.close()
        originalUrl?.let(OfflineHtml::detach)
        searchRequest.incrementAndGet()
        searchIo.shutdownNow()
        pendingWebOffset = null
        web?.engine?.load(null)
        try {
            io.submit {
                openPdf?.close()
                openBook?.close()
            }
        } catch (_: RejectedExecutionException) {
            // The application executor has already closed.
        }
    }

    private companion object {
        val OFFLINE_PAGE by lazy {
            checkNotNull(ReaderPane::class.java.getResourceAsStream("/offline-page.js"))
                .bufferedReader().use { it.readText() }
        }
        const val WHEEL_SPEED = 1.65
        const val MIN_ZOOM = ContinuousPdfView.MIN_ZOOM
        const val MAX_ZOOM = ContinuousPdfView.MAX_ZOOM
        const val ZOOM_STEP = 1.2
    }
}
