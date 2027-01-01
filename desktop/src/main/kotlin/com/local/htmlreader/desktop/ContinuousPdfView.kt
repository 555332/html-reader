package com.local.htmlreader.desktop

import javafx.animation.Animation
import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.embed.swing.SwingFXUtils
import javafx.geometry.Orientation
import javafx.scene.Cursor
import javafx.scene.canvas.Canvas
import javafx.scene.control.ScrollBar
import javafx.scene.image.Image
import javafx.scene.input.KeyCode
import javafx.scene.input.MouseButton
import javafx.scene.layout.Region
import javafx.scene.paint.Color
import javafx.scene.text.TextAlignment
import javafx.util.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class ContinuousPdfView(
    private val io: ExecutorService,
    private val onPositionChanged: (page: Int, offset: Double, zoom: Double) -> Unit
) : Region() {
    private data class Position(val page: Int, val offset: Double, val zoom: Double)
    private data class Anchor(val page: Int, val x: Double, val y: Double, val gap: Double)
    private data class Frame(val image: Image, val requestedWidth: Int) {
        val bytes: Long get() = image.width.toLong() * image.height.toLong() * 4
    }

    private val canvas = Canvas()
    private val vertical = ScrollBar().apply { orientation = Orientation.VERTICAL }
    private val horizontal = ScrollBar().apply { orientation = Orientation.HORIZONTAL }
    private val renderDelay = PauseTransition(Duration.millis(140.0)).apply { setOnFinished { scheduleRender() } }
    private val frames = LinkedHashMap<Int, Frame>(16, 0.75f, true)
    private val unreadable = mutableSetOf<Int>()
    private var cacheBytes = 0L
    private var book: PdfBook? = null
    private var sizes = emptyList<PdfPageSize>()
    private var pageAspects = DoubleArray(1)
    private var paperWidth = 1.0
    private var scrollX = 0.0
    private var scrollY = 0.0
    private var limitX = 0.0
    private var limitY = 0.0
    private var zoom = 1.0
    private var selectedPage: Int? = null
    private var pendingPosition: Position? = null
    private var lastPosition: Position? = null
    private var updatingBars = false
    private var rendering = false
    private var dragging = false
    private var dragX = 0.0
    private var dragY = 0.0
    private var pinching = false

    init {
        styleClass.add("pdf-scroll")
        accessibleText = "PDF 阅读区"
        isFocusTraversable = true
        vertical.isFocusTraversable = false
        horizontal.isFocusTraversable = false
        children.addAll(canvas, vertical, horizontal)
        vertical.valueProperty().addListener { _, _, value ->
            if (!updatingBars) scrollTo(scrollX, value.toDouble())
        }
        horizontal.valueProperty().addListener { _, _, value ->
            if (!updatingBars) scrollTo(value.toDouble(), scrollY)
        }
        canvas.setOnScroll { event ->
            when {
                event.isShortcutDown && event.deltaY != 0.0 -> {
                    if (!pinching) zoomAt(zoom * exp(event.deltaY / 450.0), event.x, event.y)
                }
                event.isShiftDown && limitX > 0.0 && event.deltaX == 0.0 -> scrollTo(scrollX - event.deltaY, scrollY)
                else -> scrollTo(scrollX - event.deltaX, scrollY - event.deltaY)
            }
            event.consume()
        }
        canvas.setOnZoomStarted { pinching = true }
        canvas.setOnZoom { event ->
            zoomAt(zoom * event.zoomFactor, event.x, event.y)
            event.consume()
        }
        canvas.setOnZoomFinished { pinching = false }
        canvas.setOnMousePressed { event ->
            if (event.button == MouseButton.PRIMARY) {
                requestFocus()
                dragX = event.sceneX
                dragY = event.sceneY
                dragging = false
            }
        }
        canvas.setOnMouseDragged { event ->
            if (event.isPrimaryButtonDown && !event.isSynthesized && (limitX > 0.0 || limitY > 0.0)) {
                dragging = true
                canvas.cursor = Cursor.CLOSED_HAND
                scrollTo(scrollX + dragX - event.sceneX, scrollY + dragY - event.sceneY)
                dragX = event.sceneX
                dragY = event.sceneY
                event.consume()
            }
        }
        canvas.setOnMouseReleased { canvas.cursor = Cursor.DEFAULT }
        canvas.setOnMouseClicked { event ->
            if (event.button == MouseButton.PRIMARY && event.clickCount == 2 && event.isStillSincePress && !dragging) {
                zoomAt(if (zoom > 1.05) 1.0 else 2.0, event.x, event.y)
                event.consume()
            }
        }
        setOnKeyPressed { event ->
            if (event.isShortcutDown || event.isAltDown) return@setOnKeyPressed
            val y = when (event.code) {
                KeyCode.UP -> scrollY - 42.0
                KeyCode.DOWN -> scrollY + 42.0
                KeyCode.PAGE_UP -> scrollY - canvas.height * 0.88
                KeyCode.PAGE_DOWN -> scrollY + canvas.height * 0.88
                KeyCode.HOME -> 0.0
                KeyCode.END -> limitY
                KeyCode.SPACE -> scrollY + canvas.height * if (event.isShiftDown) -0.88 else 0.88
                else -> return@setOnKeyPressed
            }
            scrollTo(scrollX, y)
            event.consume()
        }
    }

    fun open(book: PdfBook, pageSizes: List<PdfPageSize>, index: Int, offset: Double, zoom: Double) {
        this.book = book
        sizes = pageSizes
        pageAspects = DoubleArray(sizes.size + 1)
        for (page in sizes.indices) pageAspects[page + 1] = pageAspects[page] + sizes[page].aspectRatio
        this.zoom = validZoom(zoom)
        goTo(index, offset)
    }

    fun goTo(index: Int, offset: Double = 0.0) {
        if (sizes.isEmpty()) return
        val position = Position(index.coerceIn(sizes.indices), offset.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0, zoom)
        pendingPosition = position
        if (width > 0.0 && height > 0.0) {
            layoutView()
        } else {
            report(position)
            requestLayout()
        }
    }

    fun setZoom(requested: Double) = zoomAt(requested, canvas.width / 2.0, canvas.height / 2.0)

    fun close() {
        book = null
        renderDelay.stop()
        frames.clear()
        unreadable.clear()
        cacheBytes = 0
        canvas.graphicsContext2D.clearRect(0.0, 0.0, canvas.width, canvas.height)
    }

    override fun layoutChildren() = layoutView()

    private fun layoutView(zoomAnchor: Anchor? = null, x: Double = 0.0, y: Double = 0.0) {
        if (width <= 0.0 || height <= 0.0 || sizes.isEmpty() || book == null) return
        val anchor = zoomAnchor ?: capture(canvas.width / 2.0, 0.0)
        val barWidth = snapSizeX(vertical.prefWidth(-1.0)).coerceIn(0.0, width)
        val barHeight = snapSizeY(horizontal.prefHeight(-1.0)).coerceIn(0.0, height)
        val fullWidthPaper = fittedWidth(width)
        val fullWidthHeight = height - if (fullWidthPaper + 2 * MARGIN > width) barHeight else 0.0
        val useVertical = documentHeight(fullWidthPaper) > fullWidthHeight
        val viewportWidth = width - if (useVertical) barWidth else 0.0
        val newPaperWidth = fittedWidth(viewportWidth)
        val useHorizontal = newPaperWidth + 2 * MARGIN > viewportWidth
        val viewportHeight = height - if (useHorizontal) barHeight else 0.0
        val resized = canvas.width != viewportWidth || canvas.height != viewportHeight
        if (resized && canvas.width > 0.0) renderDelay.playFromStart()
        canvas.width = viewportWidth
        canvas.height = viewportHeight
        paperWidth = newPaperWidth
        limitX = (paperWidth + 2 * MARGIN - viewportWidth).coerceAtLeast(0.0)
        limitY = (documentHeight(paperWidth) - viewportHeight).coerceAtLeast(0.0)
        vertical.isVisible = useVertical && limitY > 0.0
        horizontal.isVisible = useHorizontal
        vertical.resizeRelocate(viewportWidth, 0.0, barWidth, viewportHeight)
        horizontal.resizeRelocate(0.0, viewportHeight, viewportWidth, barHeight)
        val target = pendingPosition
        pendingPosition = null
        if (target != null) {
            selectedPage = target.page
            val targetY = if (target.page == 0 && target.offset == 0.0) 0.0 else pageTop(target.page) + pageHeight(target.page) * target.offset
            placeViewport(if (anchor == null) limitX / 2.0 else scrollX, targetY)
        } else if (anchor != null) {
            val viewX = if (zoomAnchor == null) viewportWidth / 2.0 else x.coerceIn(0.0, viewportWidth)
            val viewY = y.coerceIn(0.0, viewportHeight)
            val targetX = paperLeft() + anchor.x * paperWidth - viewX
            val targetY = pageTop(anchor.page) + anchor.y * pageHeight(anchor.page) + anchor.gap - viewY
            placeViewport(targetX, targetY)
        } else {
            placeViewport(limitX / 2.0, scrollY)
        }
    }

    private fun zoomAt(requested: Double, x: Double, y: Double) {
        if (book == null || !requested.isFinite() || requested <= 0.0) return
        val target = validZoom(requested)
        if (target == zoom) return
        val anchor = capture(x, y)
        zoom = target
        selectedPage = null
        renderDelay.playFromStart()
        layoutView(anchor, x, y)
    }

    private fun capture(x: Double, y: Double): Anchor? {
        if (canvas.width <= 0.0 || sizes.isEmpty()) return null
        val documentY = scrollY + y
        val page = pageAt(documentY)
        val top = pageTop(page)
        val height = pageHeight(page)
        val offset = (documentY - top).coerceIn(0.0, height)
        return Anchor(page, (scrollX + x - paperLeft()) / paperWidth, offset / height, documentY - top - offset)
    }

    private fun scrollTo(x: Double, y: Double) {
        if (book == null || sizes.isEmpty()) return
        if (y.coerceIn(0.0, limitY) != scrollY) selectedPage = null
        placeViewport(x, y)
    }

    private fun placeViewport(x: Double, y: Double) {
        scrollX = x.coerceIn(0.0, limitX)
        scrollY = y.coerceIn(0.0, limitY)
        updatingBars = true
        updateBar(vertical, scrollY, limitY, canvas.height)
        updateBar(horizontal, scrollX, limitX, canvas.width)
        updatingBars = false
        paint()
        val page = currentPage()
        report(Position(page, ((scrollY - pageTop(page)) / pageHeight(page)).coerceIn(0.0, 1.0), zoom))
        scheduleRender()
    }

    private fun updateBar(bar: ScrollBar, value: Double, limit: Double, viewport: Double) {
        bar.max = limit
        bar.visibleAmount = if (limit == 0.0) 0.0 else limit * viewport / (limit + viewport)
        bar.unitIncrement = 42.0
        bar.blockIncrement = viewport * 0.88
        bar.value = value
    }

    private fun report(position: Position) {
        if (position == lastPosition) return
        lastPosition = position
        onPositionChanged(position.page, position.offset, position.zoom)
    }

    private fun fittedWidth(viewport: Double) = (viewport - 2 * MARGIN).coerceIn(1.0, 970.0) * zoom
    private fun paperLeft() = ((canvas.width - paperWidth) / 2.0).coerceAtLeast(MARGIN)
    private fun pageTop(page: Int) = MARGIN + pageAspects[page] * paperWidth + page * GAP
    private fun pageHeight(page: Int) = sizes[page].aspectRatio * paperWidth
    private fun documentHeight(width: Double) = 2 * MARGIN + pageAspects.last() * width + (sizes.size - 1) * GAP
    private fun visiblePages() = pageAt(scrollY)..pageAt(scrollY + canvas.height)
    private fun currentPage() = selectedPage ?: if (scrollY > 0.0 && scrollY == limitY) sizes.lastIndex else pageAt(scrollY)

    private fun pageAt(y: Double): Int {
        var first = 0
        var end = sizes.size
        while (end - first > 1) {
            val middle = first + (end - first) / 2
            if (pageTop(middle) <= y) first = middle else end = middle
        }
        return first
    }

    private fun paint() {
        val graphics = canvas.graphicsContext2D
        graphics.clearRect(0.0, 0.0, canvas.width, canvas.height)
        val x = paperLeft() - scrollX
        for (page in visiblePages()) {
            val y = pageTop(page) - scrollY
            val height = pageHeight(page)
            graphics.fill = Color.WHITE
            graphics.fillRect(x, y, paperWidth, height)
            val frame = frames[page]
            if (frame != null) {
                graphics.drawImage(frame.image, x, y, paperWidth, height)
            } else if (page in unreadable) {
                graphics.fill = Color.DIMGRAY
                graphics.textAlign = TextAlignment.CENTER
                graphics.fillText("无法显示此页", x + paperWidth / 2.0, y + minOf(36.0, height / 2.0))
            }
            graphics.stroke = Color.LIGHTGRAY
            graphics.strokeRect(x, y, paperWidth, height)
        }
    }

    private fun scheduleRender() {
        val activeBook = book ?: return
        if (rendering || canvas.width <= 0.0 || canvas.height <= 0.0) return
        val visible = visiblePages()
        val current = currentPage()
        val candidates = (sequenceOf(current) + visible.asSequence()).filter { it !in unreadable }.distinct()
        val delaying = renderDelay.status == Animation.Status.RUNNING
        val page = candidates.firstOrNull { frames[it] == null }
            ?: if (delaying) null else candidates.firstOrNull { frames[it]?.requestedWidth != renderWidth(it) }
                ?: (visible.last + 1).takeIf { it in sizes.indices && it !in unreadable && frames[it] == null }
        if (page == null) return
        val requestedWidth = renderWidth(page)
        rendering = true
        try {
            io.execute {
                val result = runCatching {
                    val bitmap = activeBook.render(page, requestedWidth.toDouble())
                    try {
                        Frame(SwingFXUtils.toFXImage(bitmap, null), requestedWidth)
                    } finally {
                        bitmap.flush()
                    }
                }
                Platform.runLater {
                    rendering = false
                    if (book !== activeBook) return@runLater
                    val visibleNow = visiblePages()
                    result.fold({ frame ->
                        if (page in (visibleNow.first - 1)..(visibleNow.last + 1)) cache(page, frame)
                    }, { error ->
                        unreadable.add(page)
                    })
                    paint()
                    scheduleRender()
                }
            }
        } catch (_: RejectedExecutionException) {
            rendering = false
        }
    }

    private fun renderWidth(page: Int): Int {
        val scale = scene?.window?.outputScaleX?.coerceIn(1.25, 2.0) ?: 1.25
        // Entirely visible pages share five megapixels. The two edge pages and one prefetched page are capped by PdfPageSize.
        val viewportBudgetWidth = sqrt(5_000_000.0 * paperWidth / canvas.height)
        val requested = minOf(ceil(paperWidth * scale / 128.0) * 128.0, viewportBudgetWidth)
        return sizes[page].renderWidth(requested).roundToInt().coerceAtLeast(1)
    }

    private fun cache(page: Int, frame: Frame) {
        cacheBytes -= frames.put(page, frame)?.bytes ?: 0
        cacheBytes += frame.bytes
        val visible = visiblePages()
        while (cacheBytes > CACHE_LIMIT) {
            val oldest = frames.keys.firstOrNull { it !in visible && it != page }
                ?: frames.entries.firstOrNull { (index, cached) -> index != page && cached.requestedWidth > renderWidth(index) }?.key
                ?: frames.keys.first()
            cacheBytes -= requireNotNull(frames.remove(oldest)).bytes
        }
    }

    private fun validZoom(value: Double) = value.takeIf(Double::isFinite)?.coerceIn(MIN_ZOOM, MAX_ZOOM) ?: 1.0

    companion object {
        const val MIN_ZOOM = 0.5
        const val MAX_ZOOM = 4.0
        private const val GAP = 12.0
        private const val MARGIN = 22.0
        private const val CACHE_LIMIT = 128L * 1024 * 1024
    }
}
