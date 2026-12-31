package com.local.htmlreader.data

import java.io.File
import java.io.InputStream
import java.util.UUID

/** Every path in the index is relative to this application's copy directory. */
internal fun mirrorFile(root: File, path: String): File {
    val file = File(root, path).canonicalFile
    require(file.toPath().startsWith(root.canonicalFile.toPath()) && file.parentFile != root.canonicalFile) {
        "阅读副本路径无效"
    }
    return file
}

internal fun importDocument(
    root: File, uri: String, name: String, format: DocumentFormat,
    modified: Long, previous: HtmlDocument?, input: InputStream
): HtmlDocument {
    val id = previous?.id ?: UUID.randomUUID().toString()
    val old = previous?.takeIf { it.format == format }
    val ext = when (format) {
        DocumentFormat.HTML, DocumentFormat.TEXT, DocumentFormat.MARKDOWN -> "html"
        else -> format.extensions.first()
    }
    val path = old?.sandboxRelPath ?: "$id/index.$ext"
    val mirror = DocumentConverter.save(input, mirrorFile(root, path), format)
    return HtmlDocument(
        id = id, sourceUri = uri, fileName = name, sandboxRelPath = path,
        title = mirror.title ?: name.substringBeforeLast('.').ifBlank { name },
        format = format, fileSizeBytes = mirror.bytes, sourceModified = modified,
        scrollProgress = old?.scrollProgress ?: 0f, position = old?.position ?: ReadingPosition(),
        isPinned = previous?.isPinned ?: false, addedAt = previous?.addedAt ?: System.currentTimeMillis(),
        lastOpenedAt = previous?.lastOpenedAt ?: 0L
    )
}

internal fun HtmlDocument.withPosition(value: ReadingPosition): HtmlDocument {
    val pos = value.normalized()
    return copy(scrollProgress = pos.fraction(format), position = pos)
}
