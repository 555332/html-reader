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
    val isPinned: Boolean = false
)

@Serializable
data class TocItem(
    val level: Int,
    val text: String,
    val elementId: String
)
