package com.local.htmlreader.desktop

import javafx.animation.AnimationTimer
import javafx.event.Event
import javafx.scene.Node
import javafx.scene.canvas.Canvas
import javafx.scene.input.MouseEvent
import javafx.scene.input.ScrollEvent
import javafx.scene.web.WebView
import kotlin.math.abs
import kotlin.math.exp

/** Scale wheel notches once. Only the PDF canvas needs its own animation. */
internal class WheelMotion(viewport: Node) : AnimationTimer() {
    private var lastEvent: ScrollEvent? = null
    private var remaining = 0.0
    private var lastFrame = 0L
    private var dispatching = false
    val active get() = lastEvent != null

    init {
        viewport.addEventFilter(ScrollEvent.SCROLL) { event ->
            if (dispatching) return@addEventFilter
            // Let precision touchpads, pinch, horizontal scrolling and shortcuts
            // retain their own timing. Never animate clicks on a scroll bar.
            if ((event.target !is WebView && event.target !is Canvas) ||
                event.isDirect || event.isInertia || event.touchCount > 0 ||
                event.isControlDown || event.isShiftDown || event.isMetaDown || event.isAltDown ||
                event.deltaX != 0.0 || abs(event.deltaY) < 24.0
            ) {
                cancel()
                return@addEventFilter
            }
            val distance = event.deltaY * WHEEL_SPEED
            if (event.target is WebView) {
                // WebKit already interpolates each notch. Sending a stream of
                // tiny wheel events continually restarts its animation.
                cancel()
                event.consume()
                dispatch(event, distance)
                return@addEventFilter
            }
            if (remaining * event.deltaY < 0 || lastEvent?.target !== event.target) remaining = 0.0
            if (!active) start()
            lastEvent = event
            remaining += distance
            event.consume()
        }
        viewport.addEventFilter(MouseEvent.MOUSE_PRESSED) { cancel() }
    }

    override fun handle(now: Long) {
        val source = lastEvent ?: return
        val node = source.target as Node
        if (node.scene?.window?.isFocused != true) {
            cancel()
            return
        }
        val elapsed = if (lastFrame == 0L) 16.0 else (now - lastFrame) / 1_000_000.0
        lastFrame = now
        val step = remaining * (1.0 - exp(-elapsed / 35.0))
        val dy = if (abs(remaining - step) < 1.5) remaining else step
        remaining -= dy
        try {
            dispatch(source, dy)
        } finally {
            if (remaining == 0.0) cancel()
        }
    }

    private fun dispatch(source: ScrollEvent, dy: Double) {
        // Dispatch at the original pointer position so WebKit still chooses
        // between the table of contents and the document, including at high DPI.
        val pulse = ScrollEvent(
            ScrollEvent.SCROLL, source.sceneX, source.sceneY, source.screenX, source.screenY,
            false, false, false, false, false, false, 0.0, dy, 0.0, dy,
            ScrollEvent.HorizontalTextScrollUnits.NONE, 0.0,
            ScrollEvent.VerticalTextScrollUnits.NONE, 0.0, 0, source.pickResult
        )
        dispatching = true
        try {
            Event.fireEvent(source.target, pulse)
        } finally {
            dispatching = false
        }
    }

    fun cancel() {
        if (active) stop()
        lastFrame = 0L
        lastEvent = null
        remaining = 0.0
    }

    private companion object {
        const val WHEEL_SPEED = 1.65
    }
}
