package com.local.htmlreader.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import android.webkit.*
import com.local.htmlreader.data.DocumentFormat
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReaderSettings
import com.local.htmlreader.data.TocItem
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.UUID

// Paths alone share the same localStorage. Keep one stable, isolated origin per shelf entry.
internal fun documentOrigin(id: String) =
    "https://${UUID.nameUUIDFromBytes(id.toByteArray())}.appassets.androidplatform.net"

@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class ReadingView(
    context: Context,
    root: File,
    doc: HtmlDocument,
    initial: ReaderSettings,
    initialOffset: Float = doc.scrollProgress,
    private val html: ByteArray? = null,
    private val report: (Float) -> Unit,
    private val persist: (Float, Boolean) -> Unit
) : WebView(context) {
    private val original = doc.format == DocumentFormat.HTML && html == null
    private val page = "${documentOrigin(doc.id)}/index.html"
    private val source = File(root, doc.sandboxRelPath)
    private val encoding = if (html != null || doc.format != DocumentFormat.HTML) "UTF-8" else null
    private var theme = initial.themeMode
    private var progress = initialOffset
    private var reading = false
    private var restoring = false
    private var released = false
    private val save = Runnable { persist(progress, false) }
    private val maxY get() = (computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(0)
    private val restore = Runnable {
        if (reading && restoring && !released) {
            scrollTo(0, (maxY * progress).toInt())
            restoring = false
        }
    }

    init {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = original
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            textZoom = initial.textZoom
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                if (request.isForMainFrame && request.method == "GET" && request.url.toString().substringBefore('#') == page) {
                    try {
                        val stream = html?.let(::ByteArrayInputStream) ?: source.inputStream()
                        return WebResourceResponse("text/html", encoding, 200, "OK", mapOf(
                            "Cache-Control" to "no-store",
                            "Content-Security-Policy" to "default-src 'none'; script-src 'unsafe-inline' data: blob:; " +
                                "style-src 'unsafe-inline' data: blob:; img-src data: blob:; font-src data: blob:; " +
                                "media-src data: blob:; form-action 'none'; base-uri 'none'"
                        ), stream)
                    } catch (_: IOException) {
                        return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(),
                            ByteArrayInputStream("本地副本不可用".toByteArray(Charsets.UTF_8)))
                    }
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url
                if (request.isForMainFrame && reading && target.fragment != null &&
                    target.toString().substringBefore('#') == page) {
                    restoring = false
                    evaluateJavascript(ReaderScripts.anchor(target.fragment.orEmpty()), null)
                    return true
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                reading = false
                removeCallbacks(restore)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (released || reading || url?.substringBefore('#') != page) return
                reading = true
                evaluateJavascript(ReaderScripts.theme(theme), null)
                restoring = progress > 0 && url?.contains('#') != true
                if (restoring) postDelayed(restore, 100)
            }
        }
        loadUrl(page)
    }

    fun appearance(prefs: ReaderSettings) {
        if (settings.textZoom != prefs.textZoom) settings.textZoom = prefs.textZoom
        if (theme != prefs.themeMode) {
            theme = prefs.themeMode
            if (reading) evaluateJavascript(ReaderScripts.theme(theme), null)
        }
    }

    fun refresh() {
        reading = false
        loadUrl(page)
    }

    fun outline(result: (List<TocItem>) -> Unit) {
        evaluateJavascript(ReaderScripts.outline) { value ->
            if (!released) result(runCatching {
                Json.decodeFromString<List<TocItem>>(value)
            }.getOrDefault(emptyList()))
        }
    }

    fun seek(ratio: Float) {
        restoring = false
        if (reading) scrollTo(0, (maxY * ratio.coerceIn(0f, 1f)).toInt())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) restoring = false
        return super.onTouchEvent(event)
    }

    override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
        super.onScrollChanged(x, y, oldX, oldY)
        if (!reading || restoring || released || oldY == y) return
        val range = maxY
        if (range == 0) return
        progress = (y.toFloat() / range).coerceIn(0f, 1f)
        report(progress)
        removeCallbacks(save)
        postDelayed(save, 300)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (reading && !released && visibility != VISIBLE) {
            removeCallbacks(save)
            save.run()
        }
    }

    fun release() {
        released = true
        removeCallbacks(restore)
        removeCallbacks(save)
        persist(progress, true)
        stopLoading()
        destroy()
    }
}
