package com.local.htmlreader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.system.measureNanoTime

class PreviewBenchmark {
    @get:Rule val folder = TemporaryFolder()

    @Test fun previewsBilingualDocumentsThroughTheirStoredFiles() {
        val root = fixtureRoot()
        for ((name, format) in previewFormats) {
            val source = root.resolve(name)
            assertEquals(name, format, DocumentFormat.detect(name))
            if (format == DocumentFormat.HTML) {
                assertTrue(source.readBytes().contentEquals(store(source, format).readBytes()))
                continue
            }
            PreviewBook.open(store(source, format), format).use { book ->
                assertTrue(name, book.sections.isNotEmpty())
                if (format in paginatedFormats) assertEquals(name, 2, book.sections.size)
                val rendered = book.sections.indices.joinToString("\n") { book.html(it) }
                assertTrue(name, rendered.contains("清晨，河边有白鹭"))
                assertTrue(name, rendered.contains("A white egret stands at the river at dawn."))
                assertTrue(name, rendered.contains("At dusk, shadows cross the path."))
            }
        }
    }

    @Test fun preservesPdfBytesAndRejectsMalformedDocuments() {
        val root = fixtureRoot()
        assertEquals(DocumentFormat.PDF, DocumentFormat.detect("sample.PDF"))
        for (name in listOf("sample.pdf", "scan.pdf")) {
            val source = root.resolve(name)
            val mirror = store(source, DocumentFormat.PDF)
            assertTrue(name, source.readBytes().contentEquals(mirror.readBytes()))
        }
        for (name in listOf("invalid-utf8.txt", "broken.pdf", "broken.epub", "broken.docx", "broken.xlsx", "broken.pptx")) {
            val format = requireNotNull(DocumentFormat.detect(name))
            assertThrows(name, Exception::class.java) {
                val stored = store(root.resolve(name), format)
                if (format != DocumentFormat.PDF) PreviewBook.open(stored, format).use { it.html(0) }
            }
        }
    }

    @Test fun measuresStoredDocumentPreviews() {
        assumeTrue("Set JINGYUE_QA_BENCHMARK=1 to record benchmark samples", System.getenv("JINGYUE_QA_BENCHMARK") == "1")
        val root = fixtureRoot()
        println("preview-benchmark process=android-unit-test-jvm java=${System.getProperty("java.version")} " +
            "os=${System.getProperty("os.name")} arch=${System.getProperty("os.arch")}")
        for ((name, format) in previewFormats.filterValues { it != DocumentFormat.HTML }) {
            val source = root.resolve(name)
            val mirror = store(source, format)
            val inputBytes = source.length()
            val openTimes = mutableListOf<Long>()
            val htmlTimes = mutableListOf<Long>()
            repeat(6) { sample ->
                val heapBefore = usedHeapBytes()
                val startedAt = System.nanoTime()
                PreviewBook.open(mirror, format).use { book ->
                    val openNs = System.nanoTime() - startedAt
                    val htmlNs = measureNanoTime { assertTrue(book.html(0).isNotBlank()) }
                    if (sample > 0) {
                        openTimes += openNs
                        htmlTimes += htmlNs
                        println("preview-benchmark file=$name bytes=$inputBytes sections=${book.sections.size} " +
                            "sample=$sample open_ns=$openNs first_html_ns=$htmlNs heap_before_bytes=$heapBefore " +
                            "heap_after_bytes=${usedHeapBytes()}")
                    }
                }
            }
            println("preview-benchmark median file=$name open_ns=${openTimes.sorted()[2]} first_html_ns=${htmlTimes.sorted()[2]}")
        }
    }

    private fun usedHeapBytes(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    private fun store(source: File, format: DocumentFormat): File {
        assertTrue("Missing fixture ${source.name}", source.isFile)
        val output = folder.newFolder().resolve(source.name)
        source.inputStream().use { DocumentConverter.save(it, output, format) }
        return output
    }

    private fun fixtureRoot(): File {
        val explicit = System.getenv("JINGYUE_QA_FIXTURES")?.let(::File)
        val root = explicit ?: File("../qa/build/fixtures")
        if (explicit == null) assumeTrue("Run qa/generate_fixtures.py to enable document fixture tests", root.isDirectory)
        assertTrue("Fixture directory does not exist: $root", root.isDirectory)
        return root
    }

    private companion object {
        val previewFormats = linkedMapOf(
            "sample.html" to DocumentFormat.HTML,
            "sample.xhtml" to DocumentFormat.HTML,
            "sample.txt" to DocumentFormat.TEXT,
            "sample.md" to DocumentFormat.MARKDOWN,
            "sample.epub" to DocumentFormat.EPUB,
            "sample.docx" to DocumentFormat.DOCX,
            "sample.xlsx" to DocumentFormat.XLSX,
            "sample.pptx" to DocumentFormat.PPTX,
        )
        val paginatedFormats = setOf(DocumentFormat.EPUB, DocumentFormat.XLSX, DocumentFormat.PPTX)
    }
}
