package com.local.htmlreader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.LruCache
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.OverScroller
import com.local.htmlreader.data.ReadingPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

internal const val PDF_MIN_ZOOM = 1f
internal const val PDF_MAX_ZOOM = 4f

internal class PdfViewport(
    context: Context,
    private val document: PdfDocument,
    initial: ReadingPosition,
    private val positionChanged: (ReadingPosition) -> Unit
) : ViewGroup(context) {
    private data class CachedPage(val image: PdfPageImage, val requestedWidth: Int)
    private data class RenderRequest(val page: Int, val width: Int)
    private data class TouchFrame(val x: Float, val y: Float, val span: Float)

    private val aspects = FloatArray(document.pageCount)
    private val visiblePages = mutableMapOf<Int, PageView>()
    private val failedWidths = mutableMapOf<Int, Int>()
    private val cache = object : LruCache<Int, CachedPage>(32 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: CachedPage) = value.image.bitmap.allocationByteCount
    }
    private val gap = 8f * resources.displayMetrics.density
    private val scroller = OverScroller(context)
    private var flingX = 0
    private var flingY = 0
    private var scope: CoroutineScope? = null
    private var renderJob: Job? = null
    private var multiTouch = false
    private var lastTouch: TouchFrame? = null

    // The viewport origin is relative to its first page and measured in page widths.
    // A newly discovered aspect ratio above the viewport cannot shift the current page.
    private var page = initial.page.coerceIn(0, document.pageCount - 1)
    private var top = initial.offset.coerceIn(0f, 1f) * aspect(page)
    private var restoreOffset = initial.offset.takeIf { it > 0f }
    private var left = 0f
    private var zoom = initial.zoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
    private val pageWidth get() = width * zoom

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            panBy(distanceX, distanceY)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            flingX = 0
            flingY = 0
            scroller.fling(
                0, 0, if (zoom > PDF_MIN_ZOOM) -velocityX.roundToInt() else 0, -velocityY.roundToInt(),
                -1_000_000, 1_000_000, -1_000_000, 1_000_000
            )
            postInvalidateOnAnimation()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val target = if (zoom > PDF_MIN_ZOOM) PDF_MIN_ZOOM else 2f
            changeZoom(target, e.x, e.y, e.x, e.y)
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun jumpTo(index: Int) {
        if (index !in aspects.indices) return
        scroller.forceFinished(true)
        restoreOffset = null
        page = index
        top = 0f
        updatePages()
    }

    fun setZoom(value: Float) {
        val centerX = width / 2f
        val centerY = height / 2f
        scroller.forceFinished(true)
        changeZoom(value, centerX, centerY, centerX, centerY)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        requestRender()
    }

    override fun onDetachedFromWindow() {
        scroller.forceFinished(true)
        scope?.cancel()
        scope = null
        renderJob = null
        cache.evictAll()
        visiblePages.values.forEach { it.show(null, false) }
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        updatePages()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                multiTouch = false
                lastTouch = null
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                if (!multiTouch) {
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    gestures.onTouchEvent(cancel)
                    cancel.recycle()
                }
                multiTouch = true
                lastTouch = touchFrame(event)
            }
            MotionEvent.ACTION_MOVE -> if (multiTouch) {
                val current = touchFrame(event)
                lastTouch?.let { previous ->
                    val factor = if (previous.span > 0f && current.span > 0f) current.span / previous.span else 1f
                    changeZoom(zoom * factor, previous.x, previous.y, current.x, current.y)
                }
                lastTouch = current
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (multiTouch) {
                multiTouch = false
                lastTouch = null
                requestRender()
                return true
            }
        }
        if (!multiTouch) gestures.onTouchEvent(event)
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val x = scroller.currX
            val y = scroller.currY
            val before = Triple(page, top, left)
            panBy((x - flingX).toFloat(), (y - flingY).toFloat())
            if ((x != flingX || y != flingY) && before == Triple(page, top, left)) scroller.forceFinished(true)
            flingX = x
            flingY = y
            if (scroller.isFinished) requestRender() else postInvalidateOnAnimation()
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = true
        if (page > 0 || top > 0f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (page + 1 < document.pageCount || top < lastPageLimit()) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val direction = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return super.performAccessibilityAction(action, arguments)
        }
        panBy(0f, height * .8f * direction)
        return true
    }

    private fun changeZoom(value: Float, oldX: Float, oldY: Float, newX: Float, newY: Float) {
        val oldWidth = pageWidth
        if (oldWidth <= 0f) return
        restoreOffset = null
        zoom = value.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
        left += oldX / oldWidth - newX / pageWidth
        top += oldY / oldWidth - newY / pageWidth
        updatePages()
    }

    private fun panBy(x: Float, y: Float) {
        if (pageWidth <= 0f || (x == 0f && y == 0f)) return
        restoreOffset = null
        left += x / pageWidth
        top += y / pageWidth
        updatePages()
    }

    private fun aspect(index: Int) = aspects[index].takeIf { it > 0f } ?: 1.4142f

    private fun pageSpan(index: Int) = aspect(index) + gap / width

    private fun lastPageLimit() = (aspect(aspects.lastIndex) - height / pageWidth).coerceAtLeast(0f)

    private fun updatePages() {
        if (width <= 0 || height <= 0) return
        while (top < 0f && page > 0) top += pageSpan(--page)
        while (page < aspects.lastIndex && top >= pageSpan(page)) top -= pageSpan(page++)
        top = if (page == aspects.lastIndex) top.coerceIn(0f, lastPageLimit()) else top.coerceAtLeast(0f)
        left = left.coerceIn(0f, 1f - 1f / zoom)

        val obsolete = visiblePages.keys.toMutableSet()
        var index = page
        var y = -top * pageWidth
        val x = -left * pageWidth
        while (index < document.pageCount && y < height) {
            val bottom = y + aspect(index) * pageWidth
            if (bottom > 0f) {
                obsolete.remove(index)
                val child = visiblePages.getOrPut(index) {
                    PageView(context, index).also { addViewInLayout(it, -1, LayoutParams(0, 0), true) }
                }
                child.show(cache.get(index) ?: child.content, index in failedWidths)
                child.place(x, y, x + pageWidth, bottom, width, height)
            }
            y = bottom + gap * zoom
            index++
        }
        for (hidden in obsolete) visiblePages.remove(hidden)?.let(::removeViewInLayout)

        val offset = restoreOffset ?: (top / aspect(page)).coerceIn(0f, 1f)
        positionChanged(ReadingPosition(page, offset, document.pageCount, zoom))
        requestRender()
        invalidate()
    }

    private fun requestRender() {
        if (renderJob?.isActive == true) return
        val first = nextRender() ?: return
        renderJob = scope?.launch {
            var request: RenderRequest? = first
            while (request != null) {
                val (index, targetWidth) = request
                val image = try {
                    withContext(Dispatchers.IO) { document.render(index, targetWidth) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (image == null) {
                    failedWidths[index] = targetWidth
                } else {
                    if (index == page && (restoreOffset != null || aspect(index) != image.aspect)) {
                        top = (restoreOffset ?: (top / aspect(index))) * image.aspect
                        restoreOffset = null
                    }
                    aspects[index] = image.aspect
                    cache.put(index, CachedPage(image, targetWidth))
                    failedWidths.remove(index)
                }
                updatePages()
                request = nextRender()
            }
        }
    }

    private fun nextRender(): RenderRequest? {
        if (visiblePages.isEmpty()) return null
        val fitWidth = renderWidth(width.toFloat())
        val targetWidth = if (multiTouch) fitWidth else renderWidth(pageWidth)
        val visible = visiblePages.keys.sorted()
        for (index in visible) {
            if (visiblePages[index]?.content == null && index !in failedWidths) return RenderRequest(index, targetWidth)
        }
        for (index in visible) {
            val currentWidth = visiblePages[index]?.content?.requestedWidth ?: continue
            if (currentWidth < targetWidth && targetWidth > (failedWidths[index] ?: 0)) {
                return RenderRequest(index, targetWidth)
            }
        }
        if (multiTouch || !scroller.isFinished) return null
        for (index in listOf(visible.last() + 1, visible.first() - 1)) {
            if (index in aspects.indices && index !in failedWidths && cache.get(index) == null) {
                return RenderRequest(index, fitWidth)
            }
        }
        return null
    }

    private fun renderWidth(pixels: Float) = (ceil(pixels / 256f).roundToInt() * 256).coerceIn(1, PDF_MAX_BITMAP_SIDE)

    private fun touchFrame(event: MotionEvent): TouchFrame {
        val omitted = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val count = event.pointerCount - if (omitted >= 0) 1 else 0
        var x = 0f
        var y = 0f
        for (index in 0 until event.pointerCount) {
            if (index == omitted) continue
            x += event.getX(index)
            y += event.getY(index)
        }
        x /= count
        y /= count
        var span = 0f
        for (index in 0 until event.pointerCount) {
            if (index == omitted) continue
            span += hypot(event.getX(index) - x, event.getY(index) - y)
        }
        return TouchFrame(x, y, span / count)
    }

    private class PageView(context: Context, private val index: Int) : View(context) {
        private val destination = RectF()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var content: CachedPage? = null
            private set
        private var failed = false

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun show(value: CachedPage?, error: Boolean) {
            if (content === value && failed == error) return
            content = value
            failed = error
            contentDescription = if (value != null) "PDF 第 ${index + 1} 页" else if (error) "无法显示此页" else null
            importantForAccessibility = if (contentDescription == null) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_YES
            invalidate()
        }

        fun place(x: Float, y: Float, right: Float, bottom: Float, viewportWidth: Int, viewportHeight: Int) {
            val l = floor(x).toInt().coerceIn(0, viewportWidth)
            val t = floor(y).toInt().coerceIn(0, viewportHeight)
            val r = ceil(right).toInt().coerceIn(l, viewportWidth)
            val b = ceil(bottom).toInt().coerceIn(t, viewportHeight)
            if (measuredWidth != r - l || measuredHeight != b - t) {
                measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
            }
            layout(l, t, r, b)
            destination.set(x - l, y - t, right - l, bottom - t)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.WHITE)
            val bitmap = content?.image?.bitmap
            if (bitmap != null) {
                canvas.drawBitmap(bitmap, null, destination, paint)
            } else {
                paint.color = Color.DKGRAY
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
                canvas.drawText(if (failed) "无法显示此页" else "正在加载…", width / 2f, height / 2f, paint)
            }
        }
    }
}
