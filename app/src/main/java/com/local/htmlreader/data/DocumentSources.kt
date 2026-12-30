package com.local.htmlreader.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns

internal data class Source(
    val uri: Uri,
    val name: String,
    val format: DocumentFormat,
    val modified: Long = 0L,
    val size: Long = -1L
) {
    fun matches(doc: HtmlDocument) = modified > 0 && modified == doc.sourceModified &&
        size == doc.fileSizeBytes && name == doc.fileName && format == doc.format
}

internal fun ContentResolver.source(uri: Uri): Source {
    require(uri.scheme == "content" || uri.scheme == "file") { "请选择本地文件" }
    val provided = if (uri.scheme == "content") runCatching {
        query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && it.columnCount > 0) it.getString(0) else null
        }
    }.getOrNull() else null
    val name = provided?.takeIf(String::isNotBlank) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "未命名"
    val format = DocumentFormat.detect(name) ?: DocumentFormat.detect(name, getType(uri))
    return Source(uri, name, requireNotNull(format) { "仅支持 HTML、TXT 和 Markdown" })
}

// Fetch all metadata in one query per directory, including for unchanged files.
internal fun ContentResolver.scan(tree: Uri): List<Source> {
    val files = mutableListOf<Source>()
    val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE
    )
    fun visit(id: String, depth: Int) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val folders = mutableListOf<String>()
        checkNotNull(query(children, columns, null, null, null)) { "无法访问文件夹，请重新绑定" }.use { rows ->
            while (rows.moveToNext()) {
                val child = rows.getString(0) ?: continue
                val mime = rows.getString(2)
                if (mime == Document.MIME_TYPE_DIR) {
                    if (depth > 0) folders.add(child)
                    continue
                }
                val name = rows.getString(1) ?: continue
                val format = DocumentFormat.detect(name, mime) ?: continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child)
                files.add(Source(uri, name, format, rows.getLong(3), if (rows.isNull(4)) -1 else rows.getLong(4)))
            }
        }
        folders.forEach { visit(it, depth - 1) }
    }
    visit(DocumentsContract.getTreeDocumentId(tree), 3)
    return files
}
