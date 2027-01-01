package com.local.htmlreader.desktop

import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageTree
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage
import java.io.Closeable
import java.io.File
import kotlin.math.sqrt

internal data class PdfPageSize(val width: Double, val height: Double) {
    val aspectRatio: Double get() = height / width

    fun renderWidth(requested: Double): Double = minOf(
        requested,
        4000.0 / maxOf(1.0, aspectRatio),
        sqrt(9_000_000.0 / aspectRatio)
    )
}

/** Access is confined to one worker. Search uses its own reader so it cannot delay rendering. */
internal class PdfBook(file: File) : Closeable {
    private val document = Loader.loadPDF(file, IOUtils.createTempFileOnlyStreamCache())
    private val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
    private val stripper = PageTextStripper()
    private var sizes: List<PdfPageSize>? = null
    val pageCount: Int = document.numberOfPages

    fun pageSizes(): List<PdfPageSize> = sizes ?: document.pages.map(::pageSize).also { sizes = it }

    fun render(index: Int, displayWidth: Double): BufferedImage {
        val size = sizes?.get(index) ?: pageSize(document.getPage(index))
        return renderer.renderImage(index, (size.renderWidth(displayWidth) / size.width).toFloat(), ImageType.RGB)
    }

    private fun pageSize(page: PDPage): PdfPageSize {
        val box = page.cropBox
        val rotated = page.rotation == 90 || page.rotation == 270
        val width = box.width.toDouble().takeIf(Double::isFinite)?.coerceAtLeast(1.0) ?: 1.0
        val height = box.height.toDouble().takeIf(Double::isFinite)?.coerceAtLeast(1.0) ?: 1.0
        return if (rotated) PdfPageSize(height, width) else PdfPageSize(width, height)
    }

    fun find(index: Int, query: String): String? {
        if (query.isBlank()) return null
        stripper.index = index
        val text = stripper.getText(document).replace(whitespace, " ").trim()
        val normalized = query.replace(whitespace, " ").trim()
        val match = text.indexOf(normalized, ignoreCase = true)
        if (match < 0) return null
        val start = (match - 18).coerceAtLeast(0)
        val end = (match + normalized.length + 28).coerceAtMost(text.length)
        return (if (start > 0) "…" else "") + text.substring(start, end) + (if (end < text.length) "…" else "")
    }

    override fun close() = document.close()

    private class PageTextStripper : PDFTextStripper() {
        var index = 0

        init {
            startPage = 0
            sortByPosition = true
        }

        override fun processPages(pages: PDPageTree) {
            val page = pages[index]
            if (page.hasContents()) processPage(page)
        }
    }

    private companion object {
        val whitespace = Regex("\\s+")
    }
}
