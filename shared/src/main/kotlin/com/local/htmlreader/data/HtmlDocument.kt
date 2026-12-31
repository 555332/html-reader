package com.local.htmlreader.data

import kotlinx.serialization.Serializable

@Serializable
data class HtmlDocument(
    val id: String,
    val title: String,
    val fileName: String,
    val sandboxRelPath: String,
    val format: DocumentFormat = DocumentFormat.HTML,
    val sourceUri: String? = null,
    val sourceModified: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val scrollProgress: Float = 0f,
    val lastOpenedAt: Long = 0L,
    val addedAt: Long = 0L,
    val isPinned: Boolean = false,
    val position: ReadingPosition = ReadingPosition(offset = scrollProgress)
)

data class ImportResult(val updated: List<HtmlDocument>, val failed: Int, val error: String?)

/** Zero-based page, spine item, worksheet or slide, plus a local scroll fraction. */
@Serializable
data class ReadingPosition(
    val page: Int = 0,
    val offset: Float = 0f,
    val count: Int = 1,
    val zoom: Float = 1f
) {
    fun normalized(): ReadingPosition {
        val total = count.coerceAtLeast(1)
        return ReadingPosition(
            page.coerceIn(0, total - 1),
            if (offset.isFinite()) offset.coerceIn(0f, 1f) else 0f,
            total,
            if (zoom.isFinite()) zoom.coerceIn(0.25f, 8f) else 1f
        )
    }

    fun fraction(format: DocumentFormat): Float = when (format) {
        DocumentFormat.PDF, DocumentFormat.PPTX -> (page + 1f) / count
        else -> (page + offset) / count
    }
}

@Serializable
data class TocItem(
    val level: Int,
    val text: String,
    val elementId: String
)
