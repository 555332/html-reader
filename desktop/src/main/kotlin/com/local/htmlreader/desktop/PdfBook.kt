package com.local.htmlreader.desktop

import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDPageTree
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage
import java.io.Closeable
import java.io.File
import kotlin.math.sqrt

/** Access is confined to one worker. Search uses its own reader so it cannot delay rendering. */
internal class PdfBook(file: File) : Closeable {
    private val document = Loader.loadPDF(file, IOUtils.createTempFileOnlyStreamCache())
    private val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
    private val stripper = PageTextStripper()
    val pageCount: Int = document.numberOfPages

    fun render(index: Int, displayWidth: Double): BufferedImage {
        val page = document.getPage(index)
        val box = page.cropBox
        val rotated = page.rotation == 90 || page.rotation == 270
        val width = (if (rotated) box.height else box.width).toDouble().coerceAtLeast(1.0)
        val height = (if (rotated) box.width else box.height).toDouble().coerceAtLeast(1.0)
        val scale = minOf(displayWidth / width, 4000.0 / maxOf(width, height), sqrt(9_000_000.0 / (width * height)))
        return renderer.renderImage(index, scale.toFloat(), ImageType.RGB)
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
