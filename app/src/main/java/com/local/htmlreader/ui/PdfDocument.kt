package com.local.htmlreader.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val PDF_MAX_BITMAP_SIDE = 3_000
private const val MAX_BITMAP_PIXELS = 2_000_000

internal data class PdfPageImage(val bitmap: Bitmap, val aspect: Float)

internal class PdfDocument(file: File) : Closeable {
    private val renderer = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { descriptor ->
        try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
    }

    val pageCount: Int = renderer.pageCount
    private val renderLock = Mutex()
    private var closed = false

    suspend fun render(index: Int, requestedWidth: Int): PdfPageImage? = renderLock.withLock {
        renderBitmap(index, requestedWidth)
    }

    @Synchronized
    private fun renderBitmap(index: Int, requestedWidth: Int): PdfPageImage? {
        if (closed) return null
        return renderer.openPage(index).use { page ->
            val pageWidth = page.width.coerceAtLeast(1).toFloat()
            val pageHeight = page.height.coerceAtLeast(1).toFloat()
            val widthLimit = requestedWidth.coerceIn(1, PDF_MAX_BITMAP_SIDE)
            val pixelLimit = sqrt(MAX_BITMAP_PIXELS / (pageWidth * pageHeight))
            val scale = min(pixelLimit, min(widthLimit / pageWidth, PDF_MAX_BITMAP_SIDE / pageHeight))
            val width = (pageWidth * scale).roundToInt().coerceAtLeast(1)
            val height = (pageHeight * scale).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                PdfPageImage(bitmap, pageHeight / pageWidth)
            } catch (error: Exception) {
                bitmap.recycle()
                throw error
            }
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            renderer.close()
        }
    }
}

private val searchWhitespace = Regex("\\s+")

internal suspend fun findPdfPage(context: Context, file: File, query: String, start: Int): Int? {
    val needle = query.trim().replace(searchWhitespace, " ")
    if (needle.isEmpty()) return null
    PDFBoxResourceLoader.init(context.applicationContext)
    val disk = MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)
    PDDocument.load(file, disk).use { document ->
        require(document.currentAccessPermission.canExtractContent()) { "此 PDF 禁止提取文字" }
        val count = document.numberOfPages
        val stripper = PDFTextStripper().apply { sortByPosition = true }
        for (step in 0 until count) {
            coroutineContext.ensureActive()
            val index = (start + step) % count
            stripper.startPage = index + 1
            stripper.endPage = index + 1
            val text = stripper.getText(document).replace(searchWhitespace, " ")
            if (text.contains(needle, ignoreCase = true)) return index
        }
    }
    return null
}
