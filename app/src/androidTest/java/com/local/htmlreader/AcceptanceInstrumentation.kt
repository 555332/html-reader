package com.local.htmlreader

import android.app.Activity
import android.app.Instrumentation
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AcceptanceInstrumentation : Instrumentation() {
    private lateinit var reader: Activity
    private lateinit var group: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        group = arguments?.getString("group") ?: "all"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val cases = when (group) {
            "web" -> listOf("webReaders" to ::webReaders)
            "pdf" -> listOf("pdfReaders" to ::pdfReaders)
            else -> listOf("webReaders" to ::webReaders, "pdfReaders" to ::pdfReaders)
        }
        var failures = 0
        val summary = StringBuilder()
        try {
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            reader = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            for ((index, case) in cases.withIndex()) {
                val (name, test) = case
                val status = Bundle().apply {
                    putString("class", javaClassName)
                    putString("test", name)
                    putInt("numtests", cases.size)
                    putInt("current", index + 1)
                    putString("id", "AcceptanceInstrumentation")
                }
                sendStatus(1, status)
                try {
                    test()
                    sendStatus(0, status)
                    summary.appendLine("$name passed")
                } catch (error: Throwable) {
                    failures++
                    status.putString("stack", error.stackTraceToString())
                    sendStatus(-2, status)
                    summary.appendLine("$name failed: ${error.message}")
                }
            }
        } catch (error: Throwable) {
            failures++
            summary.appendLine(error.stackTraceToString())
        } finally {
            if (::reader.isInitialized) runOnMainSync { reader.finish() }
            result.putString("stream", "\n$summary\n")
            finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
        }
    }

    private fun webReaders() {
        for (name in listOf("sample.html", "sample.xhtml", "sample.txt", "sample.md", "sample.docx")) {
            open(name)
            expectBody("A white egret stands at the river at dawn.")
            expectBody("At dusk, shadows cross the path.")
            backToShelf()
        }

        open("scroll.html")
        expectBody("Scroll fixture paragraph 160")
        javascript("window.scrollTo(0,Math.round((document.documentElement.scrollHeight-innerHeight)*0.58))")
        expectWebOffset()
        backToShelf()
        click("继续阅读")
        expectWebOffset()
        backToShelf()

        interactiveHtml()

        open("sample.epub")
        expectBody("First section")
        await("embedded EPUB image") {
            javascript("document.images.length ? document.images[0].naturalWidth : 0") == "320"
        }
        click("下一页")
        expectBody("Second section")
        backToShelf()
        click("继续阅读")
        expectBody("Second section")
        backToShelf()

        open("sample.xlsx")
        expectBody("First section")
        click("工作表 1 / 2")
        click("傍晚 Dusk")
        expectBody("Second section")
        backToShelf()

        open("sample.pptx")
        expectBody("First section")
        click("下一页")
        expectBody("Second section")
        backToShelf()

        open("long.txt")
        expectBody("Start of the long reading sample")
        click("下一页")
        await("second long-text page") {
            val text = javascript(bodyText).orEmpty()
            "Long reader line" in text && "Start of the long reading sample" !in text
        }
        backToShelf()
    }

    private fun interactiveHtml() {
        open("interactive-large.html")
        expectBody("Interactive large fixture")
        expectBody("Interactive end marker")
        await("original HTML styles") {
            javascript("""
                (() => {
                    const style = getComputedStyle(document.getElementById('fixture-increment'));
                    return style.letterSpacing === '2px' && style.outlineStyle === 'solid';
                })()
            """.trimIndent()) == "true"
        }
        await("inline script beyond 5 MiB") {
            javascript("document.getElementById('fixture-tail').dataset.scriptRan === 'yes'") == "true"
        }
        check(find("下一页", exact = true) == null) { "The large HTML fixture was paginated" }
        val initialCount = checkNotNull(webClickCount()) { "The HTML script could not read its localStorage counter" }
        click("Increment fixture counter")
        val savedCount = initialCount + 1
        await("HTML click handler updates the counter") { webClickCount() == savedCount }
        backToShelf()

        click("继续阅读")
        expectBody("Interactive large fixture")
        await("HTML localStorage survives reopening") { webClickCount() == savedCount }
        backToShelf()

        open("interactive-companion.html")
        expectBody("Interactive companion fixture")
        await("the second HTML document starts with independent localStorage") { webClickCount() == 0 }
        backToShelf()
    }

    private fun webClickCount() = javascript(
        "Number(document.getElementById('fixture-count')?.textContent)"
    )?.toIntOrNull()

    private fun pdfReaders() {
        open("sample.pdf")
        jumpPdfPage(1, 2)
        pdfZoom()?.takeIf { it != 100 }?.let { click("$it%") }
        expect("100%")
        click("查找 PDF 文字")
        enter("Review marker")
        click("查找")
        expect("第 1 页含有匹配文字")
        click("查找下一页")
        expect("第 2 页含有匹配文字")
        expectPdfPage(2)
        click("关闭查找")
        expectPdfPosition(2, 2)
        click("放大")
        expect("125%")
        backToShelf()
        click("继续阅读")
        expectPdfPage(2)
        expect("125%")
        pinchPdf(2, from = 0.14f, to = 0.34f)
        await("pinching out increases PDF zoom") { (pdfZoom() ?: 0) >= 150 }
        val enlarged = checkNotNull(pdfZoom())
        pinchPdf(2, from = 0.34f, to = 0.14f)
        await("pinching in decreases PDF zoom") { pdfZoom()?.let { it <= enlarged - 20 } == true }
        backToShelf()

        open("scan.pdf")
        expectPdfPage(1)
        assertPdfInk(1)
        click("查找 PDF 文字")
        enter("Review marker")
        click("查找")
        expect("未找到可搜索的匹配文字")
        click("关闭查找")
        backToShelf()

        val pages = context.assets.open("acceptance/manifest.json").bufferedReader().use {
            JSONObject(it.readText()).getInt("large_pdf_pages")
        }
        check(pages >= 3) { "Generate acceptance assets with at least three large PDF pages" }
        open("large.pdf")
        jumpPdfPage(1, pages)
        val scrolledPage = swipeToFollowingPdfPage(pages)
        backToShelf()
        click("继续阅读")
        expectPdfPosition(scrolledPage, pages)

        jumpPdfPage(pages, pages)
        assertPdfInk(pages)
        backToShelf()
        click("继续阅读")
        expectPdfPosition(pages, pages)
        backToShelf()
    }

    private fun jumpPdfPage(page: Int, count: Int) {
        var current: Int? = null
        await("PDF page indicator") {
            current = pdfPosition(count)
            current != null
        }
        if (current != page) {
            click("第 $current / $count 页")
            enter(page.toString())
            click("跳转")
        }
        expectPdfPosition(page, count)
    }

    private fun expectPdfPosition(page: Int, count: Int) {
        expect("第 $page / $count 页")
        expectPdfPage(page)
    }

    private fun pdfPosition(count: Int): Int? {
        val label = Regex("""第 (\d+) / $count 页""")
        val text = findNode { label.matches(it.text.orEmpty()) }?.text ?: return null
        return label.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun pdfZoom() = findNode { zoomLabel.matches(it.text.orEmpty()) }
        ?.text?.toString()?.removeSuffix("%")?.toIntOrNull()

    private fun swipeToFollowingPdfPage(count: Int): Int {
        val bounds = pdfPageBounds(1)
        val x = bounds.exactCenterX()
        val startY = bounds.top + bounds.height() * 0.82f
        val endY = bounds.top + bounds.height() * 0.18f
        var sawAdjacentPages = adjacentPdfPagesVisible()
        repeat(12) {
            touchGesture(TouchPath(x, startY, x, endY))
            waitForIdleSync()
            sawAdjacentPages = sawAdjacentPages || adjacentPdfPagesVisible()
            val page = pdfPosition(count)
            if (page != null && page > 1) {
                check(sawAdjacentPages) { "The PDF did not show pages 1 and 2 together while scrolling" }
                expectPdfPosition(page, count)
                return page
            }
        }
        error("Swiping the PDF did not advance beyond page 1")
    }

    private fun adjacentPdfPagesVisible() =
        find("PDF 第 1 页", exact = true)?.isVisibleToUser == true &&
            find("PDF 第 2 页", exact = true)?.isVisibleToUser == true

    private fun pinchPdf(page: Int, from: Float, to: Float) {
        val bounds = pdfPageBounds(page)
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        val width = bounds.width()
        touchGesture(
            TouchPath(x - width * from, y, x - width * to, y),
            TouchPath(x + width * from, y, x + width * to, y)
        )
    }

    private fun pdfPageBounds(page: Int): Rect {
        val bounds = Rect()
        await("visible bounds of PDF page $page") {
            val node = find("PDF 第 $page 页", exact = true) ?: return@await false
            node.getBoundsInScreen(bounds)
            node.isVisibleToUser && bounds.width() > 80 && bounds.height() > 80
        }
        return bounds
    }

    private data class TouchPath(val startX: Float, val startY: Float, val endX: Float, val endY: Float)

    private fun touchGesture(vararg paths: TouchPath) {
        val properties = Array(paths.size) { index ->
            MotionEvent.PointerProperties().apply { id = index; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coordinates = Array(paths.size) {
            MotionEvent.PointerCoords().apply { pressure = 1f; size = 1f }
        }
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, count: Int, progress: Float) {
            for (index in 0 until count) {
                val path = paths[index]
                coordinates[index].x = path.startX + (path.endX - path.startX) * progress
                coordinates[index].y = path.startY + (path.endY - path.startY) * progress
            }
            val event = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, count, properties, coordinates,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            try {
                check(uiAutomation.injectInputEvent(event, true)) { "Could not inject PDF touch action $action" }
            } finally {
                event.recycle()
            }
        }

        val secondPointer = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 0f)
        if (paths.size == 2) send(MotionEvent.ACTION_POINTER_DOWN or secondPointer, 2, 0f)
        for (step in 1..18) {
            SystemClock.sleep(24)
            send(MotionEvent.ACTION_MOVE, paths.size, step / 18f)
        }
        // Hold the final position so the swipe tests scrolling without a fling.
        SystemClock.sleep(120)
        send(MotionEvent.ACTION_MOVE, paths.size, 1f)
        if (paths.size == 2) send(MotionEvent.ACTION_POINTER_UP or secondPointer, 2, 1f)
        send(MotionEvent.ACTION_UP, 1, 1f)
    }

    private fun open(name: String) {
        val uri = Uri.parse("content://$fixtureAuthority/$name")
        val intent = Intent(Intent.ACTION_VIEW)
            .setClassName(targetContext.packageName, MainActivity::class.java.name)
            .setDataAndType(uri, fixtureTypes.getValue(name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        targetContext.startActivity(intent)
        expect("返回书架")
    }

    private fun backToShelf() {
        click("返回书架")
        expect("继续阅读")
        waitForIdleSync()
    }

    private fun expectBody(text: String) =
        await("WebView text: $text") { javascript(bodyText).orEmpty().contains(text) }

    private fun expectWebOffset() = await("restored WebView scroll") {
        val offset = javascript("scrollY/(document.documentElement.scrollHeight-innerHeight)")?.toDoubleOrNull()
        offset != null && offset in 0.54..0.62
    }

    private fun expectPdfPage(page: Int) = expect("PDF 第 $page 页")

    private fun assertPdfInk(page: Int) {
        await("rendered PDF content on page $page") {
            val node = find("PDF 第 $page 页") ?: return@await false
            val screenshot = uiAutomation.takeScreenshot() ?: return@await false
            val bitmap = if (screenshot.config == Bitmap.Config.HARDWARE) {
                screenshot.copy(Bitmap.Config.ARGB_8888, false)
            } else screenshot
            try {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (!bounds.intersect(0, 0, bitmap.width, bitmap.height)) return@await false
                var ink = 0
                for (y in bounds.top + 6 until bounds.bottom - 6 step 3) {
                    for (x in bounds.left + 6 until bounds.right - 6 step 3) {
                        val pixel = bitmap.getPixel(x, y)
                        if (Color.red(pixel) < 135 && Color.green(pixel) < 135 && Color.blue(pixel) < 135) {
                            if (++ink > 25) return@await true
                        }
                    }
                }
                false
            } finally {
                bitmap.recycle()
                if (bitmap !== screenshot) screenshot.recycle()
            }
        }
    }

    private fun javascript(script: String): String? {
        val value = AtomicReference<String?>()
        val done = CountDownLatch(1)
        runOnMainSync {
            val web = findWebView(reader.window.decorView)
            if (web == null) done.countDown()
            else web.evaluateJavascript(script) {
                value.set(it)
                done.countDown()
            }
        }
        done.await(3, TimeUnit.SECONDS)
        return value.get()
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun expect(label: String) = await(label) { find(label) != null }

    private fun click(label: String) = await("click $label") {
        var node = find(label, exact = true) ?: find(label)
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@await true
            node = node.parent
        }
        false
    }

    private fun enter(text: String) = await("editable field") {
        val field = findNode { it.isEditable } ?: return@await false
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
    }

    private fun find(label: String, exact: Boolean = false) = findNode { node ->
        listOf(node.text, node.contentDescription).any {
            val value = it?.toString()?.replace(whitespace, " ")?.trim()
            if (exact) value == label else value?.contains(label) == true
        }
    }

    private fun findNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun from(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.packageName == targetContext.packageName && matches(node)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { from(it)?.let { found -> return found } }
            return null
        }
        for (window in uiAutomation.windows) window.root?.let { from(it)?.let { found -> return found } }
        return uiAutomation.rootInActiveWindow?.let(::from)
    }

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 60_000
        do {
            if (condition()) return
            SystemClock.sleep(120)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Timed out waiting for $label")
    }

    private companion object {
        val whitespace = Regex("\\s+")
        val zoomLabel = Regex("""\d+%""")
        const val bodyText = "document.body ? document.body.textContent : ''"
        const val javaClassName = "com.local.htmlreader.AcceptanceInstrumentation"
    }
}
