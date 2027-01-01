package com.local.htmlreader.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.parser.Parser
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URI
import java.util.Base64
import java.util.zip.ZipFile

/** A preview owns its archive. Call from a worker, close at the end of the reading session. */
interface PreviewBook : Closeable {
    val sections: List<String>
    val title: String? get() = null
    fun html(index: Int): String

    companion object {
        fun open(file: File, format: DocumentFormat): PreviewBook = when (format) {
            DocumentFormat.PDF -> error("PDF 需要平台绘图器")
            DocumentFormat.HTML -> error("HTML 应直接流式加载到离线网页视图")
            DocumentFormat.MARKDOWN, DocumentFormat.TEXT -> PagedHtml(file, format)
            else -> {
                val archive = BookArchive(file)
                try {
                    if (format == DocumentFormat.EPUB) Epub(archive) else OfficeBook(archive, format)
                } catch (e: Throwable) {
                    archive.close()
                    throw e
                }
            }
        }
    }
}

internal fun pageHtml(body: String) = DocumentConverter.HEADER + body + "</body></html>"
internal fun escape(value: String): String = Entities.escape(value)

private val safeMarkup = Cleaner(Safelist.relaxed()
    .addTags("article", "main", "section", "aside", "figure", "figcaption", "header", "footer",
        "del", "s", "mark", "ruby", "rt", "rp", "input", "details", "summary")
    .addAttributes(":all", "id", "lang", "dir")
    .addAttributes("input", "type", "checked", "disabled")
    .removeProtocols("a", "href", "ftp", "http", "https", "mailto")
    .addProtocols("a", "href", "#").preserveRelativeLinks(true)
    .addProtocols("img", "src", "data"))

private fun clean(document: Document, archive: BookArchive? = null, base: String = ""): String {
    document.select("script,style,iframe,object,embed,form,svg,math,base,link").remove()
    for (box in document.select("input")) {
        if (box.attr("type") != "checkbox") box.remove() else box.attr("disabled", "")
    }
    var budget = 5 * 1024 * 1024
    for (image in document.select("img")) {
        val src = image.attr("src")
        val local = when {
            rasterData.containsMatchIn(src) && src.length <= budget -> src
            archive != null -> archive.image(base, src, budget)
            else -> null
        }
        if (local == null) {
            image.before(org.jsoup.nodes.TextNode(image.attr("alt")))
            image.remove()
        } else {
            image.attr("src", local)
            budget -= local.length
        }
    }
    val cleaned = safeMarkup.clean(document)
    cleaned.outputSettings().prettyPrint(false)
    return pageHtml(cleaned.body().html())
}

private val rasterData = Regex("^data:image/(png|jpeg|gif|webp);base64,", RegexOption.IGNORE_CASE)

private class PagedHtml(file: File, private val format: DocumentFormat) : PreviewBook {
    private val input = RandomAccessFile(file, "r")
    private val length = input.length()
    private val chunk = if (length <= 2 * 1024 * 1024) 2 * 1024 * 1024 else 192 * 1024
    override val sections = object : AbstractList<String>() {
        override val size = maxOf(1, ((length + chunk - 1) / chunk).toInt())
        override fun get(index: Int) = "第 ${index + 1} 段"
    }

    // Look around the requested boundary only. Adjacent pages choose the same split.
    private fun boundary(index: Int): Long {
        val point = index.toLong() * chunk
        if (point == 0L || point >= length) return minOf(point, length)
        val bytes = ByteArray(1024)
        input.seek(point - bytes.size)
        input.readFully(bytes)
        val newline = bytes.indexOfLast { it == 10.toByte() || it == '>'.code.toByte() }
        if (newline >= 0) return point - bytes.size + newline + 1
        var i = bytes.lastIndex
        while (i > 0 && bytes[i].toInt() and 0xc0 == 0x80) i--
        val amp = bytes.indexOfLast { it == '&'.code.toByte() }
        if (amp in (i - 10)..i && ';'.code.toByte() !in bytes.slice(amp until i)) i = amp
        return point - bytes.size + i
    }

    @Synchronized override fun html(index: Int): String {
        require(index in sections.indices)
        val from = boundary(index)
        val bytes = ByteArray((boundary(index + 1) - from).toInt())
        input.seek(from)
        input.readFully(bytes)
        val text = String(bytes, Charsets.UTF_8)
        val part = if (format == DocumentFormat.TEXT && sections.size > 1) {
            val body = text.substringAfter("<article>").substringBefore("</article>")
            "<article>$body</article>"
        } else text
        return clean(Jsoup.parse(part))
    }
    override fun close() = input.close()
}

internal class BookArchive(file: File) : Closeable {
    private val zip = ZipFile(file)
    init {
        if (zip.size() > 50000) {
            zip.close()
            error("文件包含过多条目")
        }
    }
    fun has(path: String) = zip.getEntry(path) != null
    fun size(path: String): Long = requireNotNull(zip.getEntry(path)) { "缺少文档内容 $path" }.size

    fun stream(path: String, limit: Int): InputStream {
        val entry = requireNotNull(zip.getEntry(path)) { "缺少文档内容 $path" }
        require(entry.size in 0..limit.toLong() && !entry.isDirectory) { "文档分区过大或无效" }
        return object : java.io.FilterInputStream(zip.getInputStream(entry)) {
            private var remaining = limit
            override fun read(): Int = super.read().also {
                if (it >= 0) require(--remaining >= 0) { "解压超出限制" }
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
                if (it > 0) {
                    remaining -= it
                    require(remaining >= 0) { "解压超出限制" }
                }
            }
        }
    }

    fun xml(path: String, limit: Int = 2 * 1024 * 1024): Document =
        stream(path, limit).use { Jsoup.parse(it, null, "", Parser.xmlParser()) }

    /** Never extract entries to disk or resolve a package relationship against the host. */
    fun resolve(base: String, reference: String): String {
        val uri = URI(reference.replace(" ", "%20"))
        require(!uri.isAbsolute && uri.rawAuthority == null)
        val path = if (uri.path.startsWith('/')) uri.path else base.substringBeforeLast('/', "") + "/" + uri.path
        val parts = mutableListOf<String>()
        for (part in path.split('/')) when (part) {
            "", "." -> Unit
            ".." -> {
                require(parts.isNotEmpty()) { "无效文档路径" }
                parts.removeAt(parts.lastIndex)
            }
            else -> {
                require('\\' !in part && ':' !in part && '\u0000' !in part)
                parts.add(part)
            }
        }
        return parts.joinToString("/")
    }

    fun image(base: String, ref: String, budget: Int): String? = runCatching {
        val path = resolve(base, ref)
        val type = when (path.substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "jpeg"
            "png", "gif", "webp" -> path.substringAfterLast('.').lowercase()
            else -> return null
        }
        val data = stream(path, minOf(2 * 1024 * 1024, budget * 3 / 4)).use { it.readBytes() }
        "data:image/$type;base64," + Base64.getEncoder().encodeToString(data)
    }.getOrNull()
    override fun close() = zip.close()
}

internal fun Element.elements(name: String) = getAllElements().filter {
    it.tagName().substringAfterLast(':').equals(name, ignoreCase = true)
}

private class Epub(private val archive: BookArchive) : PreviewBook {
    private val chapters: List<String>
    override val sections: List<String>
    override val title: String?

    init {
        require(!archive.has("META-INF/rights.xml")) { "不支持带 DRM 的 EPUB" }
        val container = archive.xml("META-INF/container.xml")
        val opf = container.elements("rootfile").first().attr("full-path")
        val book = archive.xml(opf)
        title = book.elements("title").firstOrNull()?.text()?.trim()?.take(240)?.ifBlank { null }
        val items = book.elements("item").associateBy { it.attr("id") }
        fun path(item: Element) = archive.resolve(opf, item.attr("href"))
        chapters = book.elements("itemref").map { ref ->
            val item = requireNotNull(items[ref.attr("idref")]) { "EPUB 章节索引缺失" }
            path(item).also { require(archive.has(it)) { "EPUB 章节丢失" } }
        }
        require(chapters.isNotEmpty()) { "没有可阅读章节" }
        if (archive.has("META-INF/encryption.xml")) {
            val encrypted = archive.xml("META-INF/encryption.xml").elements("CipherReference")
                .map { archive.resolve("", it.attr("URI")) }.toSet()
            require(chapters.none { it in encrypted }) { "不支持加密章节" }
        }
        val labels = linkedMapOf<String, String>()
        val nav = items.values.firstOrNull { "nav" in it.attr("properties").split(" ") }
        val ncx = items.values.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" }
        if (nav != null || ncx != null) {
            val toc = path(nav ?: ncx!!)
            if (archive.has(toc)) {
                val tree = archive.xml(toc)
                val contents = tree.elements("nav").firstOrNull { it.attr("epub:type") == "toc" } ?: tree
                val links = if (nav != null) contents.elements("a") else contents.elements("content")
                for (link in links) {
                    val href = link.attr(if (nav != null) "href" else "src")
                    val name = if (nav != null) link.text() else link.parent()?.elements("navLabel")?.firstOrNull()?.text()
                    if (name.isNullOrBlank()) continue
                    val target = runCatching { archive.resolve(toc, href) }.getOrNull() ?: continue
                    labels.putIfAbsent(target, name.take(160))
                }
            }
        }
        sections = chapters.mapIndexed { i, path -> labels[path] ?: "第 ${i + 1} 章 · " + path.substringAfterLast('/').substringBeforeLast('.') }
    }

    override fun html(index: Int): String {
        val path = chapters[index]
        return archive.stream(path, 8 * 1024 * 1024).use { clean(Jsoup.parse(it, null, ""), archive, path) }
    }
    override fun close() = archive.close()
}
