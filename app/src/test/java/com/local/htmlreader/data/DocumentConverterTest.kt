package com.local.htmlreader.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.nio.charset.CharacterCodingException

class DocumentConverterTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = folder.root.resolve("doc/index.html")

    @Test fun detectsSupportedNamesAndMimeFallbacks() {
        assertEquals(DocumentFormat.HTML, DocumentFormat.detect("网页.XHTML"))
        assertEquals(DocumentFormat.MARKDOWN, DocumentFormat.detect("demo.Md", "text/plain"))
        assertEquals(DocumentFormat.TEXT, DocumentFormat.detect("笔记", "text/plain"))
        assertNull(DocumentFormat.detect("data.zip", "text/plain"))
        assertEquals(DocumentFormat.PDF, DocumentFormat.detect("file.pdf"))
        assertNull(DocumentFormat.detect("file.doc"))
    }

    @Test fun htmlIsByteIdenticalAndStreamed() {
        val bytes = ("<title>\n 静阅  测试 </title>" + "月".repeat(500_000)).toByteArray()
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                assertTrue("read buffer exceeds 64 KiB", len <= 65536)
                return super.read(b, off, minOf(511, len))
            }
        }
        val mirror = DocumentConverter.save(input, file, DocumentFormat.HTML)
        assertEquals("静阅 测试", mirror.title)
        assertEquals(bytes.size.toLong(), mirror.bytes)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun textEscapesMarkupAcrossBufferBoundaries() {
        val source = "\uFEFF" + "a".repeat(8190) + "<script>1&2</script>\n  书"
        val mirror = DocumentConverter.save(source.byteInputStream(), file, DocumentFormat.TEXT)
        assertEquals(source.toByteArray().size.toLong(), mirror.bytes)
        val html = file.readText()
        assertTrue(html.contains("&lt;script&gt;1&amp;2&lt;/script&gt;\n  书"))
        assertFalse(html.contains('\uFEFF'))
    }

    @Test fun markdownRendersChaptersWithoutRunningHtml() {
        val source = "# 章节\n\n- **列表**\n\n<script>alert(1)</script>\n\n[x](javascript:alert(1))"
        DocumentConverter.save(source.byteInputStream(), file, DocumentFormat.MARKDOWN)
        val html = file.readText()
        assertTrue(html.contains("<h1>章节</h1>"))
        assertTrue(html.contains("<strong>列表</strong>"))
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("href=\"javascript:"))
    }

    @Test fun githubMarkdownRendersTableAndChecklist() {
        val input = "# **笔记**\n\n| 内容 | 日期 |\n| --- | --- |\n| ~~旧~~ | 周一 |\n\n- [x] 完成"
        val mirror = DocumentConverter.save(input.byteInputStream(), file, DocumentFormat.MARKDOWN)
        val html = file.readText()
        assertEquals("笔记", mirror.title)
        assertTrue(html.contains("<table>"))
        assertTrue(html.contains("<del>旧</del>"))
        assertTrue(html.contains("type=\"checkbox\""))
        assertTrue(html.contains("checked"))
    }

    @Test fun conversionFailuresLeaveExistingMirrorIntact() {
        DocumentConverter.save("原文".byteInputStream(), file, DocumentFormat.HTML)
        assertThrows(CharacterCodingException::class.java) {
            DocumentConverter.save(byteArrayOf(0xff.toByte()).inputStream(), file, DocumentFormat.TEXT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentConverter.save(ByteArray(4 * 1024 * 1024 + 1).inputStream(), file, DocumentFormat.MARKDOWN)
        }
        assertEquals("原文", file.readText())
        assertEquals(1, file.parentFile!!.listFiles()!!.size)
    }
}
