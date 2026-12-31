package com.local.htmlreader.data

import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.Heading
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.renderer.text.TextContentRenderer
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.Writer
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

enum class DocumentFormat(val label: String, vararg val extensions: String) {
    HTML("HTML", "html", "htm", "xhtml"),
    TEXT("TXT", "txt"),
    MARKDOWN("MD", "md", "markdown"),
    PDF("PDF", "pdf"),
    EPUB("EPUB", "epub"),
    DOCX("DOCX", "docx"),
    XLSX("XLSX", "xlsx"),
    PPTX("PPTX", "pptx");

    companion object {
        fun detect(name: String, mime: String? = null): DocumentFormat? {
            val extension = name.substringAfterLast('.', "").lowercase()
            entries.firstOrNull { extension in it.extensions }?.let { return it }
            if (extension.isNotEmpty()) return null
            return when (mime?.substringBefore(';')?.trim()?.lowercase()) {
                "text/html", "application/xhtml+xml" -> HTML
                "text/plain" -> TEXT
                "text/markdown", "text/x-markdown" -> MARKDOWN
                "application/pdf" -> PDF
                "application/epub+zip" -> EPUB
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> DOCX
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> XLSX
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> PPTX
                else -> null
            }
        }
    }
}

internal data class Mirror(val title: String?, val bytes: Long)

internal object DocumentConverter {
    private val htmlTitle = Regex("(?is)<title\\b[^>]*>(.*?)</title>")
    private val spaces = Regex("\\s+")
    private val extensions by lazy {
        listOf(TablesExtension.create(), StrikethroughExtension.create(), TaskListItemsExtension.create())
    }
    private val parser by lazy { Parser.builder().extensions(extensions).build() }
    private val renderer by lazy {
        HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true).build()
    }
    private val plain by lazy { TextContentRenderer.builder().build() }
    private const val MAX_MARKDOWN = 4 * 1024 * 1024
    internal const val HEADER = """<!doctype html><html lang="zh"><head><meta charset="utf-8">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <style>
        body{margin:auto;max-width:42em;padding:1.2em 1.3em 4em;color:#253730;background:#fffefa;
             font:18px/1.9 sans-serif;overflow-wrap:anywhere}
        article{white-space:pre-wrap}h1,h2,h3{line-height:1.45;margin:1.4em 0 .7em}
        h1{font-size:1.6em}h2{font-size:1.35em}img{max-width:100%;height:auto}
        blockquote{margin:1em 0;padding-left:1em;border-left:3px solid #85a397}
        a{color:#216451}pre,code{background:#edf1ea;border-radius:.4em}
        pre{padding:.8em;overflow:auto;font-size:.85em}
        table{display:block;overflow-x:auto;border-collapse:collapse;font-size:.9em}
        th,td{padding:.35em .7em;border:1px solid #87988d80;min-width:4em}
        li:has(input[type=checkbox]){list-style:none}
        </style></head><body>"""

    // Keep the previous mirror readable until the new file is complete.
    fun save(input: InputStream, file: File, format: DocumentFormat): Mirror {
        file.parentFile!!.mkdirs()
        val temp = File.createTempFile("import", ".tmp", file.parentFile)
        try {
            val result = input.buffered(64 * 1024).let { source ->
                when (format) {
                    DocumentFormat.HTML -> saveHtml(source, temp)
                    DocumentFormat.TEXT, DocumentFormat.MARKDOWN -> saveText(source, temp, format)
                    else -> {
                        val bytes = temp.outputStream().use { source.copyTo(it, 64 * 1024) }
                        if (format == DocumentFormat.PDF) {
                            val head = ByteArray(1024)
                            val length = temp.inputStream().use { it.read(head) }
                            require(length >= 8 && String(head, 0, length, Charsets.ISO_8859_1).contains("%PDF-")) {
                                "PDF 文件头无效"
                            }
                            java.io.RandomAccessFile(temp, "r").use { file ->
                                val end = ByteArray(minOf(bytes, 4096L).toInt())
                                file.seek(bytes - end.size)
                                file.readFully(end)
                                require("%%EOF" in String(end, Charsets.ISO_8859_1)) { "PDF 文件不完整" }
                            }
                            Mirror(null, bytes)
                        } else {
                            PreviewBook.open(temp, format).use { Mirror(it.title, bytes) }
                        }
                    }
                }
            }
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE)
            return result
        } finally {
            temp.delete()
        }
    }

    private fun saveHtml(source: BufferedInputStream, file: File): Mirror {
        source.mark(8192)
        val head = ByteArray(8192)
        var used = 0
        while (used < head.size) {
            val count = source.read(head, used, head.size - used)
            if (count < 0) break
            used += count
        }
        source.reset()
        val title = htmlTitle.find(String(head, 0, used, Charsets.UTF_8))
            ?.groupValues?.get(1)?.replace(spaces, " ")?.trim()?.take(240)?.ifBlank { null }
        val size = file.outputStream().use { source.copyTo(it, 64 * 1024) }
        return Mirror(title, size)
    }

    private fun saveText(source: InputStream, file: File, format: DocumentFormat): Mirror {
        var total = 0L
        var title: String? = null
        val markdown = if (format == DocumentFormat.MARKDOWN) StringBuilder() else null
        val counted = object : java.io.FilterInputStream(source) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) total += n
                require(markdown == null || total <= MAX_MARKDOWN) { "Markdown 文件超过 4 MB" }
                return n
            }
        }
        val reader = java.io.InputStreamReader(counted, Charsets.UTF_8.newDecoder())
        file.bufferedWriter().use { out ->
            out.write(HEADER)
            if (markdown == null) out.write("<article>")
            val buffer = CharArray(8192)
            var first = true
            while (true) {
                val n = reader.read(buffer)
                if (n == -1) break
                val start = if (first && buffer[0] == '\uFEFF') 1 else 0
                first = false
                if (markdown != null) markdown.append(buffer, start, n - start)
                else out.escapeText(buffer, start, n)
            }
            if (markdown == null) out.write("</article>")
            else {
                val document = parser.parse(markdown.toString())
                val heading = document.firstChild as? Heading
                if (heading?.level == 1) title = plain.render(heading).trim().take(240).ifBlank { null }
                renderer.render(document, out)
            }
            out.write("</body></html>")
        }
        return Mirror(title, total)
    }

    private fun Writer.escapeText(chars: CharArray, start: Int, end: Int) {
        var from = start
        for (i in start until end) {
            val entity = when (chars[i]) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                else -> continue
            }
            write(chars, from, i - from)
            write(entity)
            from = i + 1
        }
        write(chars, from, end - from)
    }
}
