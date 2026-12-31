package com.local.htmlreader.data

import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import javax.xml.parsers.SAXParserFactory

/** Read-only OOXML. Relationships determine display order, never ZIP entry order. */
internal class OfficeBook(private val archive: BookArchive, private val format: DocumentFormat) : PreviewBook {
    private data class Part(val path: String, val label: String, val first: Int = 0, val end: Int = Int.MAX_VALUE)
    private val parts = mutableListOf<Part>()
    override val sections: List<String>
    override val title: String? = null

    init {
        require(archive.has("[Content_Types].xml")) { "无效的 Office 文件" }
        when (format) {
            DocumentFormat.DOCX -> add("word/document.xml", "文档", "p")
            DocumentFormat.XLSX -> ordered("xl/workbook.xml", "sheet")
            DocumentFormat.PPTX -> ordered("ppt/presentation.xml", "sldId")
            else -> error("不支持此格式")
        }
        require(parts.isNotEmpty()) { "文档内容为空" }
        sections = parts.map { it.label }
    }

    private fun relationships(path: String): Map<String, String> {
        val name = path.substringBeforeLast('/') + "/_rels/" + path.substringAfterLast('/') + ".rels"
        if (!archive.has(name)) return emptyMap()
        return buildMap {
            for (rel in archive.xml(name).elements("Relationship")) {
                if (rel.attr("TargetMode").equals("External", true)) continue
                val target = runCatching { archive.resolve(path, rel.attr("Target")) }.getOrNull() ?: continue
                put(rel.attr("Id"), target)
            }
        }
    }

    private fun ordered(path: String, kind: String) {
        val links = relationships(path)
        for ((index, item) in archive.xml(path).elements(kind).withIndex()) {
            val target = requireNotNull(links[item.attr("r:id")]) { "无效文档关系" }
            if (kind == "sheet") add(target, item.attr("name"), "row")
            else {
                require(archive.has(target)) { "缺少幻灯片" }
                parts += Part(target, "幻灯片 ${index + 1}")
            }
        }
    }

    // Small files need no pre-pass. Large XML parts have a streaming row/paragraph
    // count, then only the requested window is materialized by html().
    private fun add(path: String, label: String, unit: String) {
        if (archive.size(path) <= 1024 * 1024) {
            parts += Part(path, label)
            return
        }
        var count = 0
        archive.parsePart(path, object : Handler() {
            override fun begin(name: String, attrs: Attributes) {
                if (name == unit) count++
            }
        })
        val step = if (unit == "row") 300 else 500
        for (start in 0 until maxOf(count, 1) step step) {
            val end = minOf(count, start + step)
            parts += Part(path, "$label · ${start + 1}–$end", start, end)
        }
    }

    override fun html(index: Int): String {
        val part = parts[index]
        val body = when (format) {
            DocumentFormat.XLSX -> sheet(part)
            else -> paragraphs(part)
        }
        return pageHtml("<h2>" + escape(part.label) + "</h2>" + body)
    }

    private fun paragraphs(part: Part): String {
        val html = StringBuilder()
        val images by lazy { relationships(part.path) }
        var imageBudget = 4 * 1024 * 1024
        var number = -1
        var inText = false
        var heading = false
        var tableDepth = 0
        archive.parsePart(part.path, object : Handler() {
            override fun begin(name: String, attrs: Attributes) {
                if (name == "p") {
                    number++
                    if (number >= part.end) throw Done()
                }
                if (number < part.first && part.first != 0) return
                when (name) {
                    "p" -> html.append("<p>")
                    "pStyle" -> if (attrs.value("val").startsWith("Heading", true)) {
                        heading = true
                        html.append("<strong>")
                    }
                    "t" -> inText = true
                    "tab" -> html.append("&#8195;")
                    "br" -> html.append("<br>")
                    "tbl" -> { tableDepth++; html.append("<table>") }
                    "tr" -> html.append("<tr>")
                    "tc" -> html.append("<td>")
                    "blip", "imagedata" -> {
                        val id = attrs.value("embed").ifEmpty { attrs.value("id") }
                        val target = images[id] ?: return
                        val image = archive.image("", target, imageBudget) ?: return
                        imageBudget -= image.length
                        html.append("<img src=\"").append(image).append("\">")
                    }
                }
                require(html.length <= 8 * 1024 * 1024) { "页面过大" }
            }
            override fun text(value: String) {
                if (inText) html.append(escape(value))
            }
            override fun end(name: String) {
                if (number < part.first && part.first != 0) return
                when (name) {
                    "t" -> inText = false
                    "p" -> {
                        if (heading) html.append("</strong>")
                        heading = false
                        html.append("</p>")
                    }
                    "tbl" -> if (tableDepth > 0) { tableDepth--; html.append("</table>") }
                    "tr" -> html.append("</tr>")
                    "tc" -> html.append("</td>")
                }
            }
        })
        return html.toString()
    }

    private data class Cell(val column: Int, val kind: String, val content: String)
    private fun sheet(part: Part): String {
        val rows = mutableListOf<Pair<String, MutableList<Cell>>>()
        val required = mutableSetOf<Int>()
        var row = -1
        var column = 0
        var kind = ""
        var value = StringBuilder()
        var inValue = false
        var chars = 0
        var cells = 0
        archive.parsePart(part.path, object : Handler() {
            override fun begin(name: String, attrs: Attributes) {
                if (name == "row") {
                    row++
                    if (row >= part.end) throw Done()
                    if (row >= part.first) {
                        rows += attrs.value("r").ifEmpty { (row + 1).toString() } to mutableListOf<Cell>()
                        column = 0
                    }
                }
                if (row < part.first) return
                if (name == "c") {
                    val ref = attrs.value("r").takeWhile { it in 'A'..'Z' }
                    column = if (ref.isEmpty()) column + 1 else ref.fold(0) { n, c -> n * 26 + (c - 'A') + 1 }
                    value = StringBuilder()
                    kind = attrs.value("t")
                }
                if (name == "v" || name == "t") inValue = true
            }
            override fun text(value: String) {
                if (inValue) {
                    chars += value.length
                    require(chars <= 4 * 1024 * 1024) { "表格文字过多" }
                    appendText(value)
                }
            }
            private fun appendText(s: String) { value.append(s) }
            override fun end(name: String) {
                if (row < part.first) return
                if (name == "v" || name == "t") inValue = false
                if (name == "c") {
                    require(++cells <= 100000) { "单页表格过大" }
                    if (kind == "s") value.toString().toIntOrNull()?.let { required += it }
                    rows.last().second += Cell(column, kind, value.toString())
                }
            }
        })
        val strings = sharedStrings(required)
        return buildString {
            append("<table>")
            for ((n, rowCells) in rows) {
                append("<tr><th>").append(escape(n)).append("</th>")
                var col = 0
                for (cell in rowCells) {
                    val gap = (cell.column - col - 1).coerceAtMost(16384)
                    if (gap > 0) append("<td colspan=\"$gap\"></td>")
                    val content = when (cell.kind) {
                        "s" -> strings[cell.content.toIntOrNull()] ?: ""
                        "b" -> if (cell.content == "1") "TRUE" else "FALSE"
                        else -> cell.content
                    }
                    append("<td>").append(escape(content)).append("</td>")
                    require(length <= 8 * 1024 * 1024) { "表格页面过大" }
                    col = cell.column
                }
                append("</tr>")
            }
            append("</table>")
        }
    }

    private fun sharedStrings(required: Set<Int>): Map<Int, String> {
        val path = "xl/sharedStrings.xml"
        if (required.isEmpty() || !archive.has(path)) return emptyMap()
        val found = mutableMapOf<Int, String>()
        var idx = -1
        var inText = false
        var chars = 0
        val content = StringBuilder()
        archive.parsePart(path, object : Handler() {
            override fun begin(name: String, attrs: Attributes) {
                if (name == "si") { idx++; content.clear() }
                if (name == "t" && idx in required) inText = true
            }
            override fun text(value: String) {
                if (inText) {
                    chars += value.length
                    require(chars <= 4 * 1024 * 1024) { "表格文字过多" }
                    content.append(value)
                }
            }
            override fun end(name: String) {
                if (name == "t") inText = false
                if (name == "si" && idx in required) {
                    found[idx] = content.toString()
                    if (found.size == required.size) throw Done()
                }
            }
        })
        return found
    }
    override fun close() = archive.close()
}

private fun Attributes.value(name: String): String {
    for (i in 0 until length) if (getLocalName(i) == name) return getValue(i)
    return ""
}

private class Done : SAXException()
private open class Handler : DefaultHandler() {
    open fun begin(name: String, attrs: Attributes) {}
    open fun end(name: String) {}
    open fun text(value: String) {}
    override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) = begin(localName, attrs)
    override fun endElement(uri: String, localName: String, qName: String) = end(localName)
    override fun characters(ch: CharArray, start: Int, length: Int) = text(String(ch, start, length))
    override fun resolveEntity(publicId: String?, systemId: String?) = throw SAXException("不支持外部 XML 实体")
}

private fun BookArchive.parsePart(path: String, handler: Handler) {
    val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
    // Android's Expat has no disallow-doctype-decl switch. Restrict the XML
    // preamble on both platforms and reject any entity resolver request.
    runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    stream(path, 256 * 1024 * 1024).buffered().use { source ->
        source.mark(8192)
        val bytes = ByteArray(8192)
        val n = source.read(bytes)
        require(n > 0)
        val prefix = String(bytes, 0, n, Charsets.UTF_8)
        require("<!DOCTYPE" !in prefix && '\u0000' !in prefix &&
            Regex("<[A-Za-z_]").containsMatchIn(prefix)) { "无效的 Office XML" }
        source.reset()
        try { factory.newSAXParser().parse(source, handler) } catch (_: Done) { /* requested window is complete */ }
    }
}
