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

    private fun pdfReaders() {
        open("sample.pdf")
        expectPdfPage(1)
        click("查找 PDF 文字")
        enter("Review marker")
        click("查找")
        expect("第 1 页含有匹配文字")
        click("查找下一页")
        expect("第 2 页含有匹配文字")
        expectPdfPage(2)
        click("关闭查找")
        click("放大")
        expect("125%")
        backToShelf()
        click("继续阅读")
        expectPdfPage(2)
        expect("125%")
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
        expectPdfPage(1)
        click("第 1 / $pages 页")
        enter(pages.toString())
        click("跳转")
        expectPdfPage(pages)
        assertPdfInk(pages)
        backToShelf()
        click("继续阅读")
        expectPdfPage(pages)
        backToShelf()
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
        const val bodyText = "document.body ? document.body.textContent : ''"
        const val javaClassName = "com.local.htmlreader.AcceptanceInstrumentation"
    }
}
