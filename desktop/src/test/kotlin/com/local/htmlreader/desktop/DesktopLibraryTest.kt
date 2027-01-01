package com.local.htmlreader.desktop

import com.local.htmlreader.data.DocumentFormat
import com.local.htmlreader.data.PreviewBook
import com.local.htmlreader.data.ReadingPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopLibraryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun importsAllFormatsAndDisplaysBothLanguages() {
        val fixtures = fixtureRoot()
        val library = DesktopLibrary(folder.newFolder())
        val names = listOf("sample.html", "sample.xhtml", "sample.txt", "sample.md", "sample.epub",
            "sample.docx", "sample.xlsx", "sample.pptx", "sample.pdf", "scan.pdf")
        val result = library.importFiles(names.map(fixtures::resolve))
        assertEquals(result.error, 0, result.failed)
        assertEquals(names.toSet(), result.updated.map { it.fileName }.toSet())
        for (document in result.updated) {
            assertEquals(document.fileName, DocumentFormat.detect(document.fileName), document.format)
            val stored = library.file(document)
            assertTrue(document.fileName, stored.isFile)
            if (document.format == DocumentFormat.PDF) {
                PdfBook(stored).use { assertEquals(2, it.pageCount) }
            } else if (document.format == DocumentFormat.HTML) {
                assertTrue(fixtures.resolve(document.fileName).readBytes().contentEquals(stored.readBytes()))
            } else {
                PreviewBook.open(stored, document.format).use { book ->
                    val rendered = book.sections.indices.joinToString("\n") { book.html(it) }
                    assertTrue(document.fileName, rendered.contains("清晨，河边有白鹭"))
                    assertTrue(document.fileName, rendered.contains("At dusk, shadows cross the path."))
                }
            }
        }
    }

    @Test fun keepsPositionAndPinAfterRefreshingAndReopeningTheShelf() {
        val root = folder.newFolder()
        val source = folder.newFile("journal.html")
        source.writeText("<title>原稿 / First draft</title><h1>第一章 / Chapter one</h1>")
        val library = DesktopLibrary(root)
        val document = library.importFiles(listOf(source, source)).updated.single()
        val position = ReadingPosition(page = 0, offset = .6f, count = 1, zoom = 1.4f)
        library.open(document.id)
        library.progress(document.id, position)
        library.togglePin(document.id)
        source.writeText("<title>修订 / Revised manuscript</title><h1>第一章 / Chapter one</h1>")
        val revised = library.importFiles(listOf(source)).updated.single()
        assertEquals(document.id, revised.id)
        assertEquals(document.sandboxRelPath, revised.sandboxRelPath)
        val restored = DesktopLibrary(root)
        val saved = restored.list().single()
        assertEquals("修订 / Revised manuscript", saved.title)
        assertEquals(position, saved.position)
        assertTrue(saved.isPinned)
        assertTrue(saved.lastOpenedAt > 0L)
        val stored = restored.file(saved)
        restored.remove(saved.id)
        assertTrue(DesktopLibrary(root).list().isEmpty())
        assertFalse(stored.exists())
        assertTrue(source.isFile)
    }

    @Test fun reportsInvalidInputWithoutDisruptingSuccesses() {
        val fixtures = fixtureRoot()
        val library = DesktopLibrary(folder.newFolder())
        val names = listOf("sample.md", "broken.pdf", "broken.epub", "broken.docx", "broken.xlsx",
            "broken.pptx", "invalid-utf8.txt", "unsupported.bin")
        val result = library.importFiles(names.map(fixtures::resolve))
        assertEquals(names.size - 1, result.failed)
        assertNotNull(result.error)
        assertEquals("sample.md", result.updated.single().fileName)
        assertEquals(result.updated, library.list())
    }
}
