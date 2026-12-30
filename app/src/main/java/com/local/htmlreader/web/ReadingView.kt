package com.local.htmlreader.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import android.webkit.*
import androidx.webkit.WebViewAssetLoader
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReaderSettings
import com.local.htmlreader.data.TocItem
import kotlinx.serialization.json.Json
import java.io.File

@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class ReadingView(
    context: Context,
    root: File,
    doc: HtmlDocument,
    initial: ReaderSettings,
    private val report: (Float) -> Unit,
    private val persist: (Float, Boolean) -> Unit
) : WebView(context) {
    private val page = "https://appassets.androidplatform.net/library/${doc.sandboxRelPath}"
    private val loader = WebViewAssetLoader.Builder().addPathHandler(
        "/library/${doc.sandboxRelPath.substringBeforeLast('/')}/",
        WebViewAssetLoader.InternalStoragePathHandler(context, File(root, doc.sandboxRelPath).parentFile!!)
    ).build()
    private var theme = initial.themeMode
    private var progress = doc.scrollProgress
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
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = initial.textZoom
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url
                if (request.isForMainFrame && reading && target.fragment != null &&
                    target.toString().substringBefore('#') == page) {
                    restoring = false
                    evaluateJavascript(ReaderScripts.anchor(target.fragment.orEmpty()), null)
                    return true
                }
                return target.scheme != "https" && target.scheme != "http"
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
